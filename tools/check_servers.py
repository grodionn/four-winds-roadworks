"""Run built JARs on disposable copies of installed Minecraft servers.

Name each profile server-<loader>-<minecraft> or server-<loader>-tfc-<minecraft>.
Use fabric, forge or neo as the loader and install its dependencies in mods/.
See CONTRIBUTING.md for the full command and the required JDKs.

--quick runs the rammer check and loads two strips of 96 chunks in one world.
Add --require-treads to catch a world that starts but saves no road.
For release comparisons, use --rammers --walk --base with a single job.
Each walk loads 20 strips on the same seed with no mod, the previous JAR and the candidate.

Use --resume from the first run to keep successful stages under --work.
--cache-controls reuses matching runs from the bare server and previous release.
Read report.md for the summary and results.jsonl for individual timings and failures.
"""
import argparse
from concurrent.futures import ProcessPoolExecutor, ThreadPoolExecutor, as_completed
import hashlib
import io
import json
import multiprocessing
import os
import re
import secrets
import shutil
import socket
import struct
import subprocess
import sys
import time
import zipfile
import zlib
from pathlib import Path

import nbtlib

from package_release import version_table
from saved_world import chunk_status, is_road_sign, palette_entry, road_attachments

SEED = '38473917'
STRIPS = 20
JAVA = {'1.12.2': 8, '1.16.5': 8, '1.18.2': 17, '1.19.2': 17, '1.20.1': 17, '1.21.1': 21}
LOADER_JAR = {'fabric': 'fabric', 'forge': 'forge', 'neo': 'neoforge', 'legacy-fabric': 'legacy-fabric'}
ROAD = {'minecraft:' + b for b in (
    'dirt_path', 'grass_path', 'coarse_dirt', 'cobblestone_slab', 'stone_brick_slab', 'stone_bricks', 'polished_andesite',
    'spruce_slab', 'cobblestone_stairs', 'stone_brick_stairs', 'mud_brick_slab', 'mud_bricks', 'mossy_cobblestone_slab')}
# TFC uses full cobblestone blocks for loose rock piles. Count only slabs and stairs for that material.
TFC_ROAD = tuple('tfc:' + b for b in ('grass_path/', 'mud_bricks/', 'rock/bricks/', 'rock/smooth/'))
TFC_COBBLE = tuple('tfc:' + b for b in ('rock/cobble/', 'rock/mossy_cobble/'))


def road(name):
    return name in ROAD or name.startswith(TFC_ROAD) or name.startswith(TFC_COBBLE) and name.endswith(('_slab', '_stairs'))


SLOWER = 1.15    # Repeat a slow walk before reporting a regression.
PROBLEM = re.compile(r'/ERROR\]|/FATAL\]|Exception|^\s+at |Caused by|Mixin apply failed|Error loading')


def java_for(mc, jdks):
    major = 25 if mc.startswith('26') else JAVA[mc]
    home = jdks.get(major)
    if not home:
        raise SystemExit(f'no --jdk {major}= given for Minecraft {mc}')
    return str(Path(home) / 'bin' / ('java.exe' if os.name == 'nt' else 'java'))


def servers(roots, only):
    found = {}
    for root in roots:
        for folder in sorted(Path(root).glob('server-*')):
            match = re.fullmatch(r'server-(fabric|legacy-fabric|forge|neo)(-tfc)?-(\d+\.\d+(?:\.\d+)?)', folder.name)
            if not match or folder.name in found or only and not any(o in folder.name for o in only):
                continue
            loader, tfc, game = match.groups()
            if (game == '1.12.2' and loader not in ('forge', 'legacy-fabric')
                    or game != '1.12.2' and loader == 'legacy-fabric'):
                continue
            found[folder.name] = (folder, loader, bool(tfc), game)
    return sorted(found.values(), key=lambda s: (version_key(s[3]), s[1], s[2]))


def version_key(mc):
    return tuple(int(part) for part in mc.split('.'))


def jar(folder, mc, loader):
    if folder is None:
        return None
    hits = sorted(Path(folder).glob(f'four-winds-roadworks-{mc}-{LOADER_JAR[loader]}-*.jar'))
    if hits:
        return hits[-1]
    if not mc.startswith('1.') and mc.count('.') == 2:
        for game, config in version_table().items():
            if mc in config.get('testedPatches', []) and LOADER_JAR[loader] in config['loaders']:
                return jar(folder, game, loader)
    return None


def link(target, name):
    if os.name == 'nt':
        subprocess.run(['cmd', '/c', 'mklink', '/J', str(name), str(target)], check=True, capture_output=True)
    else:
        os.symlink(target, name)


def prepare(source, work):
    """Link the shared libraries, but keep configs, logs and saves in the test copy."""
    eula = source / 'eula.txt'
    if not eula.is_file() or 'eula=true' not in eula.read_text(errors='replace').splitlines():
        raise ValueError(f'Use an installed server with an accepted EULA in {source}')
    srv = work / ('srv-' + source.name[len('server-'):])
    if not srv.exists():
        srv.mkdir(parents=True)
        for p in source.iterdir():
            if p.name in ('world', 'logs', 'mods', 'crash-reports', 'config', 'eula.txt') or p.name.startswith('qa-'):
                continue
            if p.name in ('libraries', 'versions', '.fabric'):
                link(p.resolve(), srv / p.name)
            elif p.is_dir():
                shutil.copytree(p, srv / p.name)
            else:
                shutil.copy2(p, srv / p.name)
    for d in ('world', 'logs', 'crash-reports', 'mods', 'config'):
        if (srv / d).exists():
            shutil.rmtree(srv / d)
    (srv / 'mods').mkdir()
    for m in (source / 'mods').glob('*.jar') if (source / 'mods').is_dir() else []:
        if 'four-winds' not in m.name and 'fourwinds' not in m.name:
            shutil.copy2(m, srv / 'mods' / m.name)
    return srv


def launch(srv, loader, mc):
    if loader in ('fabric', 'legacy-fabric'):
        return ['-jar', 'fabric-server.jar', 'nogui']
    if loader == 'forge' and mc in ('1.12.2', '1.16.5'):
        return ['-jar', next(srv.glob(f'forge-{mc}-*.jar')).name, 'nogui']
    family = 'net/neoforged/neoforge' if loader == 'neo' else 'net/minecraftforge/forge'
    args = sorted((srv / 'libraries' / family).glob('*/' + ('win_args.txt' if os.name == 'nt' else 'unix_args.txt')))[-1]
    return ['@' + args.relative_to(srv).as_posix(), 'nogui']


def free_ports(n):
    socks = [socket.socket() for _ in range(n)]
    try:
        for sock in socks:
            sock.bind(('127.0.0.1', 0))
        return [sock.getsockname()[1] for sock in socks]
    finally:
        for sock in socks:
            sock.close()


class Rcon:
    def __init__(self, port, password, proc, deadline, log):
        self.sock = self.connect(port, proc, deadline, log)
        try:
            self.sock.settimeout(900)
            self.send(3, password)
        except (OSError, RuntimeError, struct.error):
            self.sock.close()
            raise

    @classmethod
    def connect(cls, port, proc, deadline, log):
        # A connection to our own ephemeral port can echo commands while spawn is still loading.
        with log.open('rb') as stream:
            tail = b''
            while True:
                cls.check_server(proc, deadline, log)
                tail = tail[-64:] + stream.read()
                if b"Failed to load datapacks, can't proceed with server load" in tail:
                    raise StartFailed(f'server could not load datapacks, see {log.name}')
                if b'Done (' in tail:
                    break
                time.sleep(0.2)

        while True:
            cls.check_server(proc, deadline, log)
            try:
                sock = socket.create_connection(('127.0.0.1', port), timeout=0.25)
            except OSError:
                time.sleep(0.1)
                continue
            if sock.getsockname() != sock.getpeername():
                return sock
            sock.close()

    @staticmethod
    def check_server(proc, deadline, log):
        if proc.poll() is not None:
            raise StartFailed(f'the server stopped with code {proc.returncode} before it was ready')
        if time.time() > deadline:
            raise RuntimeError(f'the server was not ready in time, see {log.name}')

    def send(self, kind, body):
        data = struct.pack('<ii', 1, kind) + body.encode() + b'\x00\x00'
        self.sock.sendall(struct.pack('<i', len(data)) + data)
        size = struct.unpack('<i', self.read(4))[0]
        return self.read(size)[8:-2].decode(errors='replace')

    def read(self, n):
        data = b''
        while len(data) < n:
            part = self.sock.recv(n - len(data))
            if not part:
                raise RuntimeError('the server closed the console connection')
            data += part
        return data

    def run(self, command):
        return self.send(2, command)


class StartFailed(RuntimeError):
    pass


def column_check(cx, z0):
    """Compare each block with itself. Older versions lack execute if loaded, and setblock edits terrain."""
    tests = []
    for cz in range(z0, z0 + 12):
        pos = f'{cx * 16 + 8} 0 {cz * 16 + 8}'
        tests.append(f'if blocks {pos} {pos} {pos} all')
    return 'execute ' + ' '.join(tests)


def wait_for_strip(console, cx0, z0, deadline, number):
    for cx in range(cx0, cx0 + 8):
        command = column_check(cx, z0)
        while True:
            answer = console.run(command).strip()
            if answer.startswith('Test passed'):
                break
            # Older servers return an empty string when an intermediate condition cannot run.
            if answer and 'not loaded' not in answer:
                raise RuntimeError(f'strip {number}: unexpected chunk check response {answer[:150]!r}')
            if time.monotonic() >= deadline:
                raise RuntimeError(f'strip {number} was not loaded after 900 s')
            time.sleep(0.1)


def drain_last_strip(console, cx0, z0, deadline):
    # In 1.21.1 stopping immediately after ticket removal can spin in ChunkMap.processUnloads.
    # 'unless loaded' does not load chunks. Watch both ends and the middle of the test strip.
    for dx, dz in ((0, 0), (4, 6), (7, 11)):
        pos = f'{(cx0 + dx) * 16 + 8} 0 {(z0 + dz) * 16 + 8}'
        while True:
            answer = console.run('execute unless loaded ' + pos).strip()
            if answer.startswith('Test passed'):
                break
            if not answer.startswith('Test failed'):
                raise RuntimeError(f'unexpected unload check response {answer[:150]!r}')
            if time.monotonic() >= deadline:
                raise RuntimeError(f'last test strip still loaded at {pos}')
            time.sleep(0.1)
    console.run('save-all flush')


def require_final_save(text):
    # The initial save-all (and any flush after the walk) can print the same success marker.
    _, marker, after_stop = text.rpartition('Stopping server')
    if not marker or 'All dimensions are saved' not in after_stop:
        raise RuntimeError('missing final dimension save after stop')


def run_twice(row, source, work, loader, mc, mod, java, log, **options):
    """Forge 1.18.2 can fail on the first config write. Retry startup once."""
    try:
        return run_server(source, prepare(source, work), loader, mc, mod, java, log, **options)
    except StartFailed as error:
        row['launches'] = row.get('launches', 1) + 1
        # Preserve the failed attempt before the retry overwrites the log and world.
        saved = log.with_name(f'{log.stem}-failed-{time.time_ns()}.log')
        shutil.copyfile(log, saved)
        first = next((line for line in log.read_text(encoding='utf8', errors='replace').splitlines() if 'Exception' in line), str(error))
        row['warn'].append(f'{log.stem}: the server failed to start once ({first.strip()[:160]}), see {saved.name}')
        return run_server(source, prepare(source, work), loader, mc, mod, java, log, **options)


def wait_for_rammers(log, proc, deadline):
    """On 26.x the test waits for entities to tick in its own force-loaded chunks."""
    with log.open('rb') as stream:
        pending = b''
        while True:
            data = pending + stream.read()
            # Forge can keep the console thread alive after startup has failed.
            if b"Failed to load datapacks, can't proceed with server load" in data:
                raise RuntimeError(f'server could not load datapacks, see {log.name}')
            if b'Rammer check: FAILED' in data:
                raise RuntimeError(f'rammer check failed, see {log.name}')
            if b'Rammer check: PASSED' in data:
                return
            if proc.poll() is not None or time.monotonic() >= deadline:
                raise RuntimeError(f'no rammer result before the walk, see {log.name}')
            pending = data[-64:]  # A log write can split the marker.
            time.sleep(0.2)


def world_spawn(srv):
    data = nbtlib.load(srv / 'world' / 'level.dat')['Data']
    if 'SpawnX' in data:
        return [int(data['SpawnX']), int(data['SpawnZ'])]
    return [int(data['spawn']['pos'][0]), int(data['spawn']['pos'][2])]


def run_server(source, srv, loader, mc, mod, java, log, extra_args=(), walk=False, strips=STRIPS, timeout=1800,
               first_strip=0, scan_pool=None):
    if mod:
        shutil.copy2(mod, srv / 'mods' / mod.name)
    port, rcon = free_ports(2)
    password = secrets.token_hex(16)
    props = {'level-seed': SEED, 'level-name': 'world', 'online-mode': 'false', 'server-ip': '127.0.0.1',
             'server-port': str(port), 'view-distance': '6', 'simulation-distance': '4', 'spawn-monsters': 'false',
             'max-tick-time': '-1', 'spawn-protection': '0', 'pause-when-empty-seconds': '0',
             'enable-rcon': 'true', 'rcon.port': str(rcon), 'rcon.password': password, 'broadcast-rcon-to-ops': 'false'}
    for line in (source / 'server.properties').read_text(errors='replace').splitlines() if (source / 'server.properties').exists() else []:
        if line.startswith('level-type=') and line[11:] not in ('', 'DEFAULT', 'default', 'minecraft:normal', 'minecraft\\:normal'):
            props['level-type'] = line[11:]
    (srv / 'server.properties').write_text(''.join(f'{k}={v}\n' for k, v in props.items()))
    shutil.copy2(source / 'eula.txt', srv / 'eula.txt')
    result = {'strips': []}
    walked = set()
    start = time.time()
    # At EOF Forge 1.21.1 and 26.x keep writing console prompts to the server log.
    stdin = subprocess.PIPE if loader == 'forge' and version_key(mc) >= (1, 21, 1) else subprocess.DEVNULL
    with log.open('w', encoding='utf8') as out:
        proc = subprocess.Popen([java, '-Xmx4g', '-Djava.awt.headless=true', *extra_args, *launch(srv, loader, mc)], cwd=srv,
                                stdout=out, stderr=subprocess.STDOUT, stdin=stdin,
                                creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        try:
            if not walk:   # In a standalone run the rammer check stops the server.
                proc.wait(timeout=timeout)
                text = log.read_text(encoding='utf8', errors='replace')
                if proc.returncode or 'Done (' not in text:
                    raise StartFailed(f'the server stopped with code {proc.returncode} before it was ready')
                if mc == '1.21.1':
                    require_final_save(text)
                result['seconds'] = round(time.time() - start, 1)
                return result
            # The 26.x test forces a 5x5 area and starts asynchronously. A walk
            # can unload that area or even stop the server before the test starts.
            if mc.startswith('26.') and '-Dfourwinds.rammerCheck=true' in extra_args:
                wait_for_rammers(log, proc, time.monotonic() + timeout)
            console = Rcon(rcon, password, proc, start + timeout, log)
            # 1.12.2 executes RCON commands on the connection thread. Saving there
            # races the server tick. It has no walk, so let shutdown save the world.
            if mc != '1.12.2':
                console.run('save-all flush')
            done = re.search(r'Done \(([\d.,]+)s\)', log.read_text(encoding='utf8', errors='replace'))
            result['spawn'] = float(done.group(1).replace(',', '.')) if done else None
            result['done_s'] = result['spawn']  # Existing reports use 'spawn' for time to the server's Done message.
            region = re.search(r'Time elapsed: (\d+) ms', log.read_text(encoding='utf8', errors='replace'))
            if region and done:
                result['region_s'] = int(region[1]) / 1000
                result['outside_region_s'] = round(result['done_s'] - result['region_s'], 3)
            if mc != '1.12.2':
                result['at'] = world_spawn(srv)
                sx, sz = result['at']
                x0, z0 = (sx >> 4) + 13, (sz >> 4) - 6   # Start beyond the spawn chunks and their border.
                for n in range(strips):
                    cx0 = x0 + 8 * (first_strip + n)
                    began = time.monotonic()
                    console.run(f'forceload add {cx0 * 16} {z0 * 16} {cx0 * 16 + 127} {z0 * 16 + 191}')
                    wait_for_strip(console, cx0, z0, began + 900, n + 1)
                    walked.update((cx, cz) for cx in range(cx0, cx0 + 8) for cz in range(z0, z0 + 12))
                    result['strips'].append(round(time.monotonic() - began, 2))
                    console.run(f'forceload remove {cx0 * 16} {z0 * 16} {cx0 * 16 + 127} {z0 * 16 + 191}')
                result['walk'] = round(sum(result['strips']), 1)
                if mc == '1.21.1' and strips:
                    drain_last_strip(console, cx0, z0, time.monotonic() + 120)
            try:
                console.run('stop')
            except (OSError, RuntimeError):
                pass
            console.sock.close()
            proc.wait(timeout=300)
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
            if proc.stdin is not None:
                proc.stdin.close()
    if proc.returncode:
        raise RuntimeError(f'server exited with code {proc.returncode}, see {log.name}')
    if mc == '1.21.1':
        require_final_save(log.read_text(encoding='utf8', errors='replace'))
    if mc == '1.12.2':
        result['at'] = world_spawn(srv)
    started = time.monotonic()
    result.update(scan(srv / 'world', walked, scan_pool))
    result['scan_s'] = round(time.monotonic() - started, 2)
    return result


def region_files(world):
    regions = world / 'region'
    if (world / 'dimensions/minecraft/overworld/region').is_dir():
        regions = world / 'dimensions/minecraft/overworld/region'
    return sorted(regions.glob('*.mca'))


def scan(world, walked, pool=None):
    """Count only the walked chunks when possible. Their neighbours may still be saving at shutdown."""
    regions = region_files(world)
    if not pool or len(walked) < 384:
        return scan_regions(regions, walked)
    # Index requested chunks by region. Each process reads its own sectors after the server exits.
    groups = {}
    for cx, cz in walked:
        groups.setdefault((cx // 32, cz // 32), set()).add((cx, cz))
    pending = []
    for region in regions:
        _, rx, rz, _ = region.name.split('.')
        points = sorted(groups.get((int(rx), int(rz)), ()))
        for i in range(0, len(points), 96):
            pending.append(pool.submit(scan_regions, [region], set(points[i:i + 96])))
    parts = [job.result() for job in pending]
    return {key: sum(p[key] for p in parts) for key in ('chunks', 'roads', 'signs', 'treads')}


def scan_regions(regions, walked):
    chunks = roads = signs = treads = 0
    for region in regions:
        _, rx, rz, _ = region.name.split('.')
        x0, z0 = int(rx) * 32, int(rz) * 32
        with region.open('rb') as stream:
            table = stream.read(4096)
            for start in range(0, len(table), 4):
                if walked and (x0 + start // 4 % 32, z0 + start // 128) not in walked:
                    continue
                sector = int.from_bytes(table[start:start + 3], 'big')
                if not sector:
                    continue
                stream.seek(sector * 4096)
                size, compression = struct.unpack('>IB', stream.read(5))
                if compression != 2:
                    continue
                root = nbtlib.File.parse(io.BytesIO(zlib.decompress(stream.read(size - 1))))
                level = root['Level'] if 'Level' in root else root
                status = chunk_status(level)
                if status is not None:
                    if str(status) not in ('minecraft:full', 'full'):
                        continue
                elif not level.get('TerrainPopulated'):   # 1.12.2
                    continue
                if walked and (int(level['xPos']), int(level['zPos'])) != (x0 + start // 4 % 32, z0 + start // 128):
                    continue
                chunks += 1
                if status is not None:
                    treads += sum(len(tag['floors']) for kind, tag in road_attachments(root) if kind == 'floor')
                else:
                    treads += len(root.get('fourwindsroadworks:road_ground', {}).get('floor', ()))
                for entity in level.get('block_entities', level.get('TileEntities', [])):
                    if is_road_sign(entity):
                        signs += 1
                for section in level.get('sections', level.get('Sections', [])):
                    roads += count_roads(section)
    return {'chunks': chunks, 'roads': roads, 'signs': signs, 'treads': treads}


def quick_start(mc, tfc, strips):
    """Pick a stretch with generated treads on the test seed. Full walks start at zero."""
    if strips >= STRIPS or mc == '1.12.2':
        return 0
    if mc.startswith('26.') or (tfc and mc == '1.20.1'):
        return 18
    if mc == '1.16.5':
        # Both loaders cross roads in strips 5 and 6. Strips 7 and 8 miss them on seed 38473917.
        return 5
    if tfc and mc == '1.21.1':
        return 7
    return 1


def count_roads(section):
    if 'block_states' in section:
        palette, data = section['block_states'].get('palette', []), section['block_states'].get('data')
    elif 'Palette' in section:
        palette, data = section['Palette'], section.get('BlockStates')
    else:
        return 0   # 1.12.2 uses numeric IDs. Forge records the road positions separately.
    names = [palette_entry(entry)[0] for entry in palette]
    wanted = {i for i, n in enumerate(names) if road(n)}
    if not wanted:
        return 0
    if len(names) == 1 or data is None:
        return 4096
    bits = max(4, (len(names) - 1).bit_length())
    per, mask, found = 64 // bits, (1 << bits) - 1, 0
    # Padding in the last word looks like palette entry zero, which may itself be a road.
    for i, word in enumerate(data):
        word = int(word) & 0xFFFFFFFFFFFFFFFF
        for slot in range(min(per, 4096 - i * per)):
            if (word >> (slot * bits)) & mask in wanted:
                found += 1
    return found


def problems(log):
    """Error lines of a server log, without times and numbers, so two runs can be compared."""
    lines = set()
    for line in log.read_text(encoding='utf8', errors='replace').splitlines():
        if PROBLEM.search(line):
            line = re.sub(r'^\[[^\]]*\] ?', '', line)
            lines.add(re.sub(r'\d+', '#', line.strip())[:240])
    return lines


def classes(path):
    with zipfile.ZipFile(path) as archive:
        return {i.filename: archive.read(i.filename) for i in archive.infolist() if i.filename.endswith('.class')}


def compare_classes(new, base):
    if base is None:
        return 'no last release'
    a, b = classes(base), classes(new)
    changed = sum(1 for name in a.keys() & b.keys() if a[name] != b[name])
    return f'{changed} changed, {len(b.keys() - a.keys())} new, {len(a.keys() - b.keys())} gone of {len(b)}'


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    parser.add_argument('--servers', nargs='+', required=True, help='folders holding server-<loader>-<minecraft> folders')
    parser.add_argument('--new', required=True, help='folder of the JARs to check, as package_release.py stages them')
    parser.add_argument('--base', help='folder of the last release JARs')
    parser.add_argument('--work', required=True, help='folder for server copies, logs and the report')
    parser.add_argument('--jdk', action='append', default=[], help='MAJOR=JAVA_HOME, for 8, 17, 21 and 25')
    parser.add_argument('--only', nargs='*', help='only servers whose folder name holds one of these, such as 1.16.5 or neo-tfc')
    parser.add_argument('--strips', type=int, help='96-chunk strips to walk (default 20, or 2 with --quick)')
    parser.add_argument('--quick', action='store_true', help='check the candidate alone, one start per profile')
    parser.add_argument('--require-treads', action='store_true',
                        help='require saved treads, or a Four Winds sign on Legacy Fabric')
    parser.add_argument('--jobs', type=int, default=1, help='concurrent profiles, default 1 for stable timing')
    parser.add_argument('--resume', action='store_true', help='save and reuse successful stages in this --work directory')
    parser.add_argument('--cache-controls', type=Path, help='reuse matching bare and baseline runs for --walk')
    parser.add_argument('--rammers', action='store_true', help='run the rammer check')
    parser.add_argument('--walk', action='store_true', help='time a walk without the mod, with the last release and with the new build')
    args = parser.parse_args()
    if args.require_treads and not (args.quick or args.walk):
        parser.error('--require-treads requires --quick or --walk')
    if args.quick and (args.walk or args.cache_controls):
        parser.error('--quick runs only the candidate, use --walk separately for comparisons')
    if args.jobs < 1 or (args.strips is not None and args.strips < 1):
        parser.error('--jobs and --strips must be positive')
    if args.strips is None:
        args.strips = 2 if args.quick else STRIPS
    if args.cache_controls and not args.walk:
        parser.error('--cache-controls requires --walk')
    sys.stdout.reconfigure(errors='replace', line_buffering=True)
    jdks = {int(k): v for k, v in (item.split('=', 1) for item in args.jdk)}
    work = Path(args.work)
    (work / 'logs').mkdir(parents=True, exist_ok=True)
    results = work / 'results.jsonl'
    selected = [(case, mod) for case in servers(args.servers, args.only)
                if (mod := jar(args.new, case[3], case[1])) is not None]
    if not selected:
        parser.error('no matching servers and candidate JARs')
    if args.cache_controls and not args.resume and any((work / ('srv-' + case[0].name[7:])).exists() for case, _ in selected):
        parser.error('choose a fresh --work directory when using cached controls')
    rows = []
    start = time.monotonic()
    workers = min(4, args.jobs, max(1, (os.cpu_count() or 1) // args.jobs))
    # Scan a save only after its server stops. With one job, read it in this process.
    with ProcessPoolExecutor(max_workers=workers, mp_context=multiprocessing.get_context('spawn')) as pool, \
            results.open('w' if args.resume else 'a', encoding='utf8') as out:
        args.scan_pool = pool if workers > 1 else None
        for row in completed_profiles(selected, args, jdks, work):
            rows.append(row)
            out.write(json.dumps(row, ensure_ascii=False) + '\n')
            out.flush()
            report(work / 'report.md', rows)
            print(f'[{len(rows)}/{len(selected)}] {row["server"]} {row["verdict"]} ({time.monotonic() - start:.1f}s total)',
                  *row['fail'], *row['warn'], sep='\n   ', flush=True)
    sys.exit(1 if any(row['fail'] for row in rows) else 0)


def completed_profiles(selected, args, jdks, work):
    if args.jobs == 1:
        for case, mod in selected:
            yield check_profile(case, mod, args, jdks, work)
        return
    pool = ThreadPoolExecutor(max_workers=args.jobs)
    try:
        pending = [pool.submit(check_profile, case, mod, args, jdks, work) for case, mod in selected]
        for task in as_completed(pending):
            yield task.result()
    finally:
        pool.shutdown(cancel_futures=True)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def control_key(source, java, args):
    # Controls depend on the checker, server, loader, local dependencies and JVM, never on the candidate.
    key = hashlib.sha256()

    def add(value):
        key.update(str(value).encode('utf8') + b'\0')

    for value in (SEED, args.strips, args.jobs, java, digest(Path(java)), digest(Path(__file__)),
                  digest(Path(__file__).with_name('saved_world.py')), os.cpu_count(), nbtlib.__version__):
        add(value)
    jdk = Path(java).parent.parent
    for path in (jdk / 'release', jdk / 'bin/server/jvm.dll', jdk / 'lib/server/libjvm.so',
                 jdk / 'lib/server/libjvm.dylib', jdk / 'jre/bin/server/jvm.dll'):
        if path.is_file():
            add(digest(path))
    for var in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'):
        add(os.environ.get(var))
    for entry in sorted(source.iterdir()):
        if entry.name in ('world', 'logs', 'crash-reports', 'config') or entry.name.startswith('qa-'):
            continue
        for path in sorted(entry.rglob('*')) if entry.is_dir() else [entry]:
            if path.is_file():
                add(path.relative_to(source))
                add(digest(path))
    return key.hexdigest()


def complete(m, mc, strips):
    return bool(m.get('done_s')) and (m['chunks'] > 0 if mc == '1.12.2' else m['chunks'] == strips * 96)


def check_chunks(row, m, mc, strips, label):
    # Legacy Fabric writes vanilla signs but has no saved road layer.
    signs_only = row['server'].startswith('legacy-fabric-')
    if label == 'new' and not m['signs' if signs_only else 'treads']:
        problems = row['fail'] if row['require_treads'] else row['warn']
        problems.append('no Four Winds signs near spawn' if signs_only else 'no generated road treads on the walk')
    if not complete(m, mc, strips):
        row['fail'].append(f'{label}: missing Done timer or incomplete world ({m["chunks"]} chunks)')


def check_errors(row, fresh):
    ours = [line for line in fresh if re.search(r'fourwinds|four winds|roadworks', line, re.I)]
    if ours:
        row['fail'].append(f'{len(ours)} mod error lines: ' + ours[0])
    elif fresh:
        row['warn'].append(f'{len(fresh)} other error lines: ' + fresh[0])


def save_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(f'.{os.getpid()}.tmp')
    tmp.write_text(json.dumps(value, default=sorted), encoding='utf8')
    tmp.replace(path)


def stage_key(inputs, mod, options):
    identity = (mod.name, digest(mod)) if mod else None
    return hashlib.sha256(json.dumps([inputs, identity, options], sort_keys=True).encode()).hexdigest()


def restore_stage(log, key):
    try:
        state = json.loads(log.with_suffix('.json').read_text(encoding='utf8'))
        if state['key'] == key and state['log'] == digest(log):
            result = state['result']
            if state['checksum'] == hashlib.sha256(json.dumps(result, sort_keys=True).encode()).hexdigest():
                return result
    except (OSError, KeyError, ValueError, TypeError):
        pass  # An interrupted write, edited log or missing checkpoint means running the stage again.
    return None


def check_profile(case, new, args, jdks, work):
    source, loader, tfc, mc = case
    name = source.name[len('server-'):]
    base = jar(args.base, mc, loader)
    row = {'server': name, 'jar': new.name if new else None, 'fail': [], 'warn': []}
    row.update(quick=args.quick, jobs=args.jobs, strips=args.strips, launches=0, resumed=[],
               require_treads=args.require_treads)
    start = time.monotonic()
    print(f'== {name}: {new.name}\n', end='', flush=True)
    java = java_for(mc, jdks)
    resume = getattr(args, 'resume', False)

    def stage(mod, log, *, retry=False, **options):
        # Keep each completed stage so an interrupted walk doesn't invalidate the rammer check.
        key = stage_key(inputs, mod, options) if resume and not retry else None
        label = log.stem[len(name) + 1:]
        if key:
            saved = restore_stage(log, key)
            if saved is not None:
                row['resumed'].append(label)
                print(f'   {name} {label}: resumed', flush=True)
                return saved
            log.with_suffix('.json').unlink(missing_ok=True)
        folder = work / 'runs' / inputs[:16] if resume else work
        before = len(row['warn'])
        started = time.monotonic()
        row['launches'] += 1
        result = run_twice(row, source, folder, loader, mc, mod, java, log,
                           scan_pool=getattr(args, 'scan_pool', None), **options)
        result['elapsed_s'] = round(time.monotonic() - started, 2)
        if key and len(row['warn']) == before:
            if options.get('walk') and not complete(result, mc, args.strips):
                return result
            if options.get('extra_args') and 'Rammer check: PASSED' not in log.read_text(encoding='utf8', errors='replace'):
                return result
            if mod == new and any(re.search(r'fourwinds|four winds|roadworks', line, re.I) for line in problems(log)):
                return result
            checksum = hashlib.sha256(json.dumps(result, sort_keys=True).encode()).hexdigest()
            save_json(log.with_suffix('.json'), dict(key=key, log=digest(log), result=result, checksum=checksum))
        return result

    try:
        inputs = control_key(source, java, args) if resume or args.cache_controls else None
        row['classes'] = compare_classes(new, base)
        has_rammers = loader != 'legacy-fabric'
        if args.quick or (args.rammers and has_rammers):
            log = work / 'logs' / (name + ('-quick.log' if args.quick else '-rammers.log'))
            flags = []
            if has_rammers:
                flags.append('-Dfourwinds.rammerCheck=true')
                if not args.quick:
                    flags.append('-Dfourwinds.rammerCheck.exit=true')
                if mc.startswith('26'):
                    flags.append('-Dfourwinds.rammerCheck.at=448,112')
            first = quick_start(mc, tfc, args.strips) if args.quick else 0
            measured = stage(new, log, extra_args=flags, walk=args.quick, strips=args.strips, first_strip=first)
            if flags:
                text = log.read_text(encoding='utf8', errors='replace')
                row['rammers'] = 'PASSED' if 'Rammer check: PASSED' in text else 'FAILED'
                if row['rammers'] != 'PASSED':
                    row['fail'].append('rammer check did not pass, see ' + log.name)
            if args.quick:
                row['new'] = measured
                if mc != '1.12.2':
                    measured['first_strip'] = first
                check_chunks(row, measured, mc, args.strips, 'new')
                check_errors(row, sorted(problems(log)))
        if args.walk:
            runs = {}
            cache = inputs if args.cache_controls else None
            order = [('bare', None), ('base', base), ('new', new)] if base else [('bare', None), ('new', new)]
            for rnd in (1, 2):
                for label, mod in order if rnd == 1 else [o for o in order if o[0] != 'bare'][::-1]:
                    log = work / 'logs' / f'{name}-{label}-{rnd}.log'
                    saved = None
                    if cache and rnd == 1 and label != 'new':
                        ident = digest(mod) if mod else 'bare'
                        saved = args.cache_controls / name / f'{cache}-{ident}.json'
                    if saved and saved.is_file():
                        measured = json.loads(saved.read_text(encoding='utf8'))
                        measured['cached'] = True
                        measured['problems'] = set(measured['problems'])
                    else:
                        measured = stage(mod, log, retry=rnd == 2, walk=True, strips=args.strips)
                        measured['problems'] = problems(log)
                        if saved and not row['warn'] and complete(measured, mc, args.strips):
                            save_json(saved, measured)
                    check_chunks(row, measured, mc, args.strips, label)
                    status = 'cached' if measured.get('cached') else 'resumed' if f'{label}-{rnd}' in row['resumed'] else 'fresh'
                    print(f'   {name} {label} ({status}): Done {measured.get("done_s")} s, walk {measured.get("walk")} s, '
                          f'{measured["chunks"]} chunks, {measured["roads"]} road blocks, {measured["signs"]} signposts', flush=True)
                    runs.setdefault(label, []).append(measured)
                if rnd == 1 and not (base and mc != '1.12.2' and runs['new'][0]['walk'] > SLOWER * runs['base'][0]['walk']):
                    break
            best = {label: min(found, key=lambda m: (bool(m.get('cached')), m.get('walk') or m.get('spawn') or 0)) for label, found in runs.items()}
            for label, m in best.items():
                row[label] = {k: v for k, v in m.items() if k != 'problems'}
            quiet = set().union(*(m['problems'] for m in runs['bare']))
            if base:
                quiet |= set().union(*(m['problems'] for m in runs['base']))
            fresh = sorted(set().union(*(m['problems'] for m in runs['new'])) - quiet)
            check_errors(row, fresh)
            n, b = best['new'], best.get('base')
            if b and n.get('walk') and b.get('walk') and n['walk'] > SLOWER * b['walk']:
                row['warn'].append(f'walk {n["walk"]} s against {b["walk"]} s for the last release')
            if b and b['roads'] and abs(n['roads'] - b['roads']) > 0.05 * b['roads']:
                row['warn'].append(f'{n["roads"]} road blocks against {b["roads"]} for the last release')
    except Exception as error:
        row['fail'].append(f'{type(error).__name__}: {error}')
    row['verdict'] = 'FAIL' if row['fail'] else 'WARN' if row['warn'] else 'OK'
    row['elapsed_s'] = round(time.monotonic() - start, 2)
    return row


def report(path, rows):
    def cell(row, label, key):
        value = row.get(label, {}).get(key)
        return '' if value is None else str(value)
    lines = ['| Server | Verdict | Rammers | Server Done s (none / last / new) | Walk s (none / last / new) | Slowest strip s (last / new) '
             '| Road blocks (none / last / new) | Treads (last / new) | Signposts (last / new) | Classes against the last release |',
             '| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |']
    for row in rows:
        slowest = ' / '.join(str(max(row.get(k, {}).get('strips') or [0]) or '') for k in ('base', 'new'))
        lines.append(f"| {row['server']} | {row['verdict']} | {row.get('rammers', '')} | "
                     f"{cell(row, 'bare', 'spawn')} / {cell(row, 'base', 'spawn')} / {cell(row, 'new', 'spawn')} | "
                     f"{cell(row, 'bare', 'walk')} / {cell(row, 'base', 'walk')} / {cell(row, 'new', 'walk')} | {slowest} | "
                     f"{cell(row, 'bare', 'roads')} / {cell(row, 'base', 'roads')} / {cell(row, 'new', 'roads')} | "
                     f"{cell(row, 'base', 'treads')} / {cell(row, 'new', 'treads')} | "
                     f"{cell(row, 'base', 'signs')} / {cell(row, 'new', 'signs')} | {row.get('classes', '')} |")
    notes = [f"- **{row['server']}**: " + '; '.join(row['fail'] + row['warn']) for row in rows if row['fail'] or row['warn']]
    header = []
    if rows and rows[0].get('quick'):
        header.append(f"Quick check, candidate only. Rammers and {rows[0]['strips']} strips in one world.")
    if rows and rows[0].get('require_treads'):
        header.append('Each candidate walk needs saved road treads, or a Four Winds sign on Legacy Fabric.')
    if rows and rows[0].get('jobs', 1) > 1:
        header.append('Concurrent servers share CPU. Use a single job to benchmark.')
    reused = [r['server'] + '/' + key for r in rows for key in ('bare', 'base') if r.get(key, {}).get('cached')]
    if reused:
        header.append('Cached controls: ' + ', '.join(reused))
    resumed = [r['server'] + ' (' + ', '.join(r['resumed']) + ')' for r in rows if r.get('resumed')]
    if resumed:
        header.append('Resumed stages (previous timings): ' + ', '.join(resumed))
    if header:
        lines = header + [''] + lines
    path.write_text('\n'.join(lines + [''] + notes) + '\n', encoding='utf8')


if __name__ == '__main__':
    main()
