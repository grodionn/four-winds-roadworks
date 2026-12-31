"""Fast checks of the server runner, without starting Minecraft."""
import io
import json
import struct
import sys
import tempfile
import unittest
import zipfile
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

import check_servers as check


class ServerChecks(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.source = self.root / 'server-fabric-1.16.5'
        self.source.mkdir()
        (self.source / 'eula.txt').write_text('eula=true\n')
        self.case = self.source, 'fabric', False, '1.16.5'
        self.new = self.root / 'candidate.jar'
        self.old = self.root / 'four-winds-roadworks-1.16.5-fabric-0.6.1.jar'
        for f in self.new, self.old:
            with zipfile.ZipFile(f, 'w') as archive:
                archive.writestr('Mod.class', b'Mod')
        self.args = SimpleNamespace(quick=False, walk=True, jobs=1, strips=2, rammers=False, require_treads=False,
                                    base=self.root, cache_controls=self.root / 'cache')
        self.calls = []
        self.slow = False

    def test_jar_for_a_patch_prefers_an_exact_build(self):
        table = {'26.4': {'testedPatches': ['26.4.1'], 'loaders': {'forge': []}}}
        self.enterContext(patch.object(check, 'version_table', return_value=table))
        base = self.root / 'four-winds-roadworks-26.4-forge-0.8.1.jar'
        patch_jar = self.root / 'four-winds-roadworks-26.4.1-forge-0.8.1.jar'
        base.touch()
        self.assertEqual(check.jar(self.root, '26.4.1', 'forge'), base)
        self.assertIsNone(check.jar(self.root, '26.4.99', 'forge'))
        self.assertIsNone(check.jar(self.root, '26.4.1', 'neo'))
        patch_jar.touch()
        self.assertEqual(check.jar(self.root, '26.4.1', 'forge'), patch_jar)

    def launch(self, row, source, work, loader, mc, mod, java, log, **options):
        self.calls.append((mod, options))
        log.write_text('Rammer check: PASSED', encoding='utf8')
        seconds = 3 if self.slow and mod == self.new else 1
        strips = options['strips']
        return dict(spawn=5, done_s=5, chunks=96 * strips, roads=500 if mod else 0, signs=2,
                    treads=500 if mod else 0,
                    walk=seconds, strips=[seconds / strips] * strips)

    def profile(self, name):
        work = self.root / name
        (work / 'logs').mkdir(parents=True, exist_ok=True)
        self.calls.clear()
        with patch.object(check, 'run_twice', self.launch), patch.object(check, 'java_for', return_value=sys.executable):
            return check.check_profile(self.case, self.new, self.args, {}, work)

    def test_runner_never_accepts_the_server_eula(self):
        eula = self.source / 'eula.txt'
        eula.write_text('eula=false')
        with self.assertRaisesRegex(ValueError, 'accepted EULA'):
            check.prepare(self.source, self.root)
        self.assertEqual(eula.read_text(), 'eula=false')
        self.assertFalse((self.root / 'srv-fabric-1.16.5').exists())

    def test_quick_runs_rammers_and_walk_once(self):
        self.args.quick, self.args.walk, self.args.cache_controls = True, False, None
        row = self.profile('quick')
        self.assertEqual((row['verdict'], row['rammers']), ('OK', 'PASSED'))
        (mod, options), = self.calls
        self.assertEqual(mod, self.new)
        self.assertTrue(options['walk'])
        self.assertNotIn('-Dfourwinds.rammerCheck.exit=true', options['extra_args'])
        self.assertEqual(options['first_strip'], 5)

    def test_failed_start_log_survives_retry(self):
        row = dict(warn=[])
        log = self.root / 'retry.log'
        log.write_text('loader Exception', encoding='utf8')

        def run(*args, **options):
            if row.get('launches') != 2:
                raise check.StartFailed('loader')
            log.write_text('Done', encoding='utf8')
            return {'seconds': 5}

        with patch.object(check, 'run_server', run), patch.object(check, 'prepare'):
            result = check.run_twice(row, self.source, self.root, 'fabric', '1.16.5', None, 'java', log)
        saved, = self.root.glob('retry-failed-*.log')
        self.assertEqual((result, saved.read_text(), log.read_text()), ({'seconds': 5}, 'loader Exception', 'Done'))
        self.assertIn(saved.name, row['warn'][0])

    def test_self_stopping_1211_server_requires_final_save(self):
        log = self.root / 'rammers.log'
        proc = Mock(returncode=0)
        proc.poll.return_value = 0
        proc.wait.side_effect = lambda **kw: log.write_text('Done (1s)\nRammer check: PASSED\n', encoding='utf8')
        with patch.object(check, 'launch', return_value=[]), patch.object(check.subprocess, 'Popen', return_value=proc):
            with self.assertRaisesRegex(RuntimeError, 'final dimension save'):
                check.run_server(self.source, self.root, 'neo', '1.21.1', None, 'java', log, walk=False)

    def test_classic_profiles_use_only_their_own_loaders(self):
        for loader in ('forge', 'forge-tfc', 'legacy-fabric', 'fabric', 'neo'):
            (self.root / f'server-{loader}-1.12.2').mkdir()
        (self.root / 'server-legacy-fabric-1.16.5').mkdir()
        old = check.servers([self.root], ['1.12.2'])
        self.assertEqual([(loader, tfc) for _, loader, tfc, _ in old],
                         [('forge', False), ('forge', True), ('legacy-fabric', False)])
        self.assertEqual(check.servers([self.root], []), old + [self.case])

    def test_legacy_spawn_reads_shutdown_save_without_rcon_flush(self):
        srv = self.root / 'legacy'
        srv.mkdir()
        log = self.root / 'legacy.log'
        events = []
        process = Mock(returncode=0)
        process.poll.return_value = 0
        process.wait.side_effect = lambda **kw: events.append('wait')
        console = Mock()
        console.run.side_effect = events.append

        def spawn(folder):
            self.assertEqual(folder, srv)
            events.append('read')
            return [212, 240]

        with patch.object(check, 'launch', return_value=[]), \
                patch.object(check.subprocess, 'Popen', return_value=process), \
                patch.object(check, 'Rcon', return_value=console), \
                patch.object(check, 'world_spawn', side_effect=spawn), \
                patch.object(check, 'scan', return_value=dict(chunks=1, roads=0, signs=0)):
            result = check.run_server(self.source, srv, 'forge', '1.12.2', None, 'java', log, walk=True)
        self.assertEqual(events, ['stop', 'wait', 'read'])
        self.assertEqual(result['at'], [212, 240])
        self.assertEqual(result['strips'], [])

    def test_wait_for_release_checks_tickets_without_loading_or_removing_other_chunks(self):
        console = Mock()
        console.run.side_effect = ['Test failed', 'Test passed', 'Test passed', 'Test passed', 'Saved the game']
        with patch.object(check.time, 'sleep') as pause:
            check.drain_last_strip(console, -2, -1, check.time.monotonic() + 10)
        pause.assert_called_once()
        self.assertEqual([call.args[0] for call in console.run.call_args_list], [
            'execute unless loaded -24 0 -8', 'execute unless loaded -24 0 -8',
            'execute unless loaded 40 0 88', 'execute unless loaded 88 0 168', 'save-all flush'])

    def test_unload_timeout_and_bad_command_are_not_success(self):
        for reply, error in [('Test failed', 'still loaded'), ('Unknown command', 'unexpected')]:
            console = Mock()
            console.run.return_value = reply
            with self.subTest(reply=reply), self.assertRaisesRegex(RuntimeError, error):
                check.drain_last_strip(console, 0, 0, check.time.monotonic() - 1)

    def test_early_save_does_not_certify_shutdown(self):
        for log in ['All dimensions are saved', 'All dimensions are saved\nStopping server\nSaving worlds']:
            with self.assertRaisesRegex(RuntimeError, 'final dimension save'):
                check.require_final_save(log)
        check.require_final_save('Stopping server\nSaving worlds\nAll dimensions are saved')

    def test_console_waits_for_spawn_and_rejects_its_own_socket(self):
        log = self.root / 'latest.log'
        log.write_bytes(b'Preparing spawn area: 5%\nDo')
        proc = Mock()
        proc.poll.return_value = None
        echoed, server = Mock(), Mock()
        echoed.getpeername.return_value = echoed.getsockname.return_value = ('127.0.0.1', 2000)
        server.getsockname.return_value = ('127.0.0.1', 2001)
        server.getpeername.return_value = ('127.0.0.1', 2000)

        def finish(_):
            connect.assert_not_called()
            with log.open('ab') as stream:
                stream.write(b'ne (1.5s)!\n')

        with patch.object(check.socket, 'create_connection', side_effect=[echoed, server]) as connect, \
                patch.object(check.time, 'sleep', side_effect=finish) as delay, \
                patch.object(check.Rcon, 'send') as send:
            console = check.Rcon(2000, 'test', proc, check.time.time() + 2, log)
        delay.assert_called_once()
        echoed.close.assert_called_once()
        self.assertIs(console.sock, server)
        send.assert_called_once_with(3, 'test')

    def test_no_console_when_server_exits_or_never_becomes_ready(self):
        log = self.root / 'latest.log'
        log.write_bytes(b'Preparing spawn area: 5%')
        proc = Mock()
        with patch.object(check.socket, 'create_connection') as connect:
            proc.poll.return_value = 1
            with self.assertRaises(check.StartFailed):
                check.Rcon(2000, 'test', proc, check.time.time() + 1, log)
            proc.poll.return_value = None
            with self.assertRaisesRegex(RuntimeError, 'not ready'):
                check.Rcon(2000, 'test', proc, check.time.time() - 1, log)
            connect.assert_not_called()

    def test_wait_for_rammers_handles_split_log_line(self):
        log = self.root / 'latest.log'
        log.write_bytes(b'Rammer check: PAS')
        proc = Mock()
        proc.poll.return_value = None

        def finish(_):
            with log.open('ab') as stream:
                stream.write(b'SED\n')

        with patch.object(check.time, 'sleep', side_effect=finish) as delay:
            check.wait_for_rammers(log, proc, check.time.monotonic() + 1)
        delay.assert_called_once()

    def test_startup_failure_while_forge_is_still_running(self):
        log = self.root / 'latest.log'
        proc = Mock()
        proc.poll.return_value = None
        log.write_bytes(b"Failed to load datapacks, can't proceed ")

        def finish(_):
            with log.open('ab') as stream:
                stream.write(b'with server load')

        with patch.object(check.time, 'sleep', side_effect=finish):
            with self.assertRaisesRegex(RuntimeError, 'could not load datapacks'):
                check.wait_for_rammers(log, proc, check.time.monotonic() + 1)

    def test_wait_for_rammers_rejects_failure_exit_and_timeout(self):
        log = self.root / 'latest.log'
        proc = Mock()
        proc.poll.return_value = None
        log.write_bytes(b'Rammer check: FAILED 1\n')
        with self.assertRaisesRegex(RuntimeError, 'rammer check failed'):
            check.wait_for_rammers(log, proc, check.time.monotonic() + 1)
        log.write_bytes(b'No result\n')
        with self.assertRaisesRegex(RuntimeError, 'no rammer result'):
            check.wait_for_rammers(log, proc, check.time.monotonic() - 1)
        proc.poll.return_value = 1
        with self.assertRaisesRegex(RuntimeError, 'no rammer result'):
            check.wait_for_rammers(log, proc, check.time.monotonic() + 1)

    def test_26_walk_waits_for_rammers_then_releases_only_its_strip(self):
        srv = self.root / 'modern'
        srv.mkdir()
        log = self.root / 'modern.log'
        calls = []
        process = Mock(returncode=0)
        process.poll.return_value = 0
        console = Mock()
        console.run.side_effect = calls.append
        with patch.object(check, 'launch', return_value=[]), \
                patch.object(check.subprocess, 'Popen', return_value=process), \
                patch.object(check, 'Rcon', return_value=console), \
                patch.object(check, 'wait_for_rammers', side_effect=lambda *a: calls.append('rammers')), \
                patch.object(check, 'wait_for_strip', side_effect=lambda *a: calls.append('ready')), \
                patch.object(check, 'world_spawn', return_value=[-512, -288]), \
                patch.object(check, 'scan', return_value=dict(chunks=96, roads=1, signs=0)):
            check.run_server(self.source, srv, 'fabric', '26.2', None, 'java', log,
                             extra_args=['-Dfourwinds.rammerCheck=true'], walk=True, strips=1)
        self.assertEqual(calls, ['rammers', 'save-all flush', 'forceload add -304 -384 -177 -193',
                                 'ready', 'forceload remove -304 -384 -177 -193', 'stop'])

    def test_forge_closes_the_console_pipe_even_if_startup_fails(self):
        for version in ('1.21.1', '26.3'):
            with self.subTest(version=version):
                self.check_forge_pipe(version)

    def check_forge_pipe(self, version):
        server = self.root / ('forge-' + version)
        server.mkdir()
        proc = Mock()
        proc.poll.return_value = None
        with patch.object(check, 'launch', return_value=[]), \
                patch.object(check.subprocess, 'Popen', return_value=proc) as start, \
                patch.object(check, 'Rcon', side_effect=check.StartFailed('no console')):
            with self.assertRaisesRegex(check.StartFailed, 'no console'):
                check.run_server(self.source, server, 'forge', version, None, 'java', self.root / 'log', walk=True)
        self.assertIs(start.call_args.kwargs['stdin'], check.subprocess.PIPE)
        proc.kill.assert_called_once()
        proc.wait.assert_called_once()
        proc.stdin.close.assert_called_once()

    def test_reuse_controls_only_while_inputs_match(self):
        self.assertEqual(self.profile('first')['verdict'], 'OK')
        self.assertEqual(len(self.calls), 3)
        self.assertTrue(self.profile('repeat')['base']['cached'])
        self.assertEqual([m for m, _ in self.calls], [self.new])
        with zipfile.ZipFile(self.old, 'a') as archive:
            archive.writestr('Changed.class', b'Changed')
        self.profile('changed-jar')
        self.assertEqual([m for m, _ in self.calls], [self.old, self.new])
        (self.source / 'server.properties').write_text('level-type=flat', encoding='utf8')
        self.profile('changed-world')
        self.assertEqual(len(self.calls), 3)

    def test_slow_walk_rechecks_the_baseline(self):
        self.profile('first')
        self.slow = True
        row = self.profile('repeat')
        self.assertEqual([m for m, _ in self.calls], [self.new, self.new, self.old])
        self.assertFalse(row['base'].get('cached'))
        self.assertEqual(row['verdict'], 'WARN')

    def test_missing_chunks_fail(self):
        self.assertFalse(check.complete(dict(done_s=2, chunks=191), '1.16.5', 2))
        self.assertFalse(check.complete(dict(done_s=None, chunks=192), '1.16.5', 2))
        self.assertTrue(check.complete(dict(done_s=2, chunks=1), '1.12.2', 2))

    def test_read_only_chunk_probes_cover_all_96_chunks(self):
        console = Mock()
        console.run.side_effect = ['', 'That position is not loaded', 'Test passed, count: 1'] + ['Test passed. Count: 1'] * 7
        with patch.object(check.time, 'sleep') as sleep:
            check.wait_for_strip(console, -6, -10, float('inf'), 3)
        self.assertEqual(sleep.call_count, 2)
        commands = [call.args[0] for call in console.run.call_args_list]
        self.assertEqual(commands[0], commands[1])
        self.assertEqual(commands[1], commands[2])
        self.assertEqual(len(commands[2:]), 8)
        expected = set()
        for x in range(-6, 2):
            for z in range(-10, 2):
                pos = f'{16 * x + 8} 0 {16 * z + 8}'
                expected.add(f'{pos} {pos} {pos} all')
        self.assertEqual({p for c in commands for p in c.split(' if blocks ')[1:]}, expected)
        for x in [-1875000, 1874988]:
            self.assertLess(len(check.column_check(x, x)), 1024)

    def test_unexpected_reply_and_unloaded_column_cannot_pass(self):
        console = Mock()
        console.run.return_value = 'Unknown or incomplete command'
        with self.assertRaisesRegex(RuntimeError, 'unexpected'):
            check.wait_for_strip(console, 0, 0, 0, 1)
        console.run.return_value = ''
        with self.assertRaisesRegex(RuntimeError, 'not loaded'):
            check.wait_for_strip(console, 0, 0, 0, 1)

    def test_resume_only_restarts_changed_stages(self):
        self.args.resume, self.args.rammers, self.args.cache_controls = True, True, None
        self.assertEqual(self.profile('runs')['launches'], 4)
        result = self.profile('runs')
        self.assertEqual(self.calls, [])
        self.assertEqual(result['resumed'], ['rammers', 'bare-1', 'base-1', 'new-1'])
        with zipfile.ZipFile(self.new, 'a') as archive:
            archive.writestr('New.class', b'New')
        self.assertEqual(self.profile('runs')['resumed'], ['bare-1', 'base-1'])
        self.assertEqual([mod for mod, _ in self.calls], [self.new, self.new])
        with zipfile.ZipFile(self.old, 'a') as archive:
            archive.writestr('Old.class', b'Old')
        self.profile('runs')
        self.assertEqual([mod for mod, _ in self.calls], [self.old])
        (self.source / 'server.properties').write_text('level-type=flat', encoding='utf8')
        self.assertEqual(self.profile('runs')['launches'], 4)
        with patch.object(check, 'SEED', '123'):
            self.assertEqual(self.profile('runs')['launches'], 4)

    def test_interruption_does_not_lose_finished_controls(self):
        self.args.resume, self.args.cache_controls = True, None
        original = self.launch

        def crash(*args, **kwargs):
            if args[5] == self.new:
                raise KeyboardInterrupt()
            return original(*args, **kwargs)

        with patch.object(self, 'launch', crash), self.assertRaises(KeyboardInterrupt):
            self.profile('interrupted')
        self.assertEqual(self.profile('interrupted')['resumed'], ['bare-1', 'base-1'])
        self.assertEqual([mod for mod, _ in self.calls], [self.new])

    def test_resume_rejects_incomplete_world_and_bad_logs(self):
        self.args.resume, self.args.cache_controls = True, None
        original = self.launch

        def broken(*args, **kwargs):
            measured = original(*args, **kwargs)
            if args[5] == self.new:
                measured['chunks'] -= 1
            return measured

        with patch.object(self, 'launch', broken):
            self.assertEqual(self.profile('run')['verdict'], 'FAIL')
        self.assertEqual(self.profile('run')['launches'], 1)
        logs = self.root / 'run/logs'
        (logs / 'fabric-1.16.5-new-1.log').write_text('edited')
        self.assertEqual(self.profile('run')['launches'], 1)
        path = logs / 'fabric-1.16.5-base-1.json'
        state = json.loads(path.read_text())
        state['result']['roads'] += 1
        path.write_text(json.dumps(state))
        self.assertEqual(self.profile('run')['launches'], 1)
        self.assertEqual(self.calls[0][0], self.old)
        path.write_text('{')
        self.assertEqual(self.profile('run')['launches'], 1)

    def test_failed_rammers_are_not_reused(self):
        self.args.resume, self.args.quick, self.args.walk, self.args.cache_controls = True, True, False, None
        original = self.launch

        def bad_rammer(*args, **kwargs):
            measurement = original(*args, **kwargs)
            args[7].write_text('Rammer check: FAILED 1')
            return measurement

        with patch.object(self, 'launch', bad_rammer):
            self.assertEqual(self.profile('quick')['verdict'], 'FAIL')
        self.assertEqual(self.profile('quick')['launches'], 1)
        self.assertEqual(self.profile('quick')['launches'], 0)
        self.args.resume = False
        self.assertEqual(self.profile('quick')['launches'], 1)

    def test_resume_keeps_slow_walk_confirmation_fresh(self):
        self.args.resume, self.args.cache_controls = True, None
        self.slow = True
        self.profile('slow')
        row = self.profile('slow')
        self.assertEqual([mod for mod, _ in self.calls], [self.new, self.old])
        self.assertEqual(row['verdict'], 'WARN')

    def test_split_scan_matches_serial_across_region_boundaries(self):
        # The second slot repeats the first chunk's coordinates. Reject it on both sides of zero.
        region = self.root / 'region'
        region.mkdir()
        walked = {(cx, cz) for cx in range(-16, 16) for cz in range(12)}
        for rx in (-1, 0):
            cx = rx * 16
            nbt = check.nbtlib
            status = 'Status' if rx < 0 else 'status'
            data = nbt.File({status: nbt.String('minecraft:full'), 'xPos': nbt.Int(cx), 'zPos': nbt.Int(0),
                             'fourwindsroadworks': nbt.Compound({'road_tread': nbt.Compound({
                                 'floors': nbt.IntArray([0, 1, 256])})}),
                             'block_entities': nbt.List([
                                 nbt.Compound({'id': nbt.String('minecraft:sign'),
                                               'Text1': nbt.String('sign.fourwindsroadworks.destination')}),
                                 nbt.Compound({'id': nbt.String('minecraft:barrel'),
                                               'LootTable': nbt.String('fourwindsroadworks:chests/roadside')})])})
            raw = io.BytesIO()
            data.write(raw)
            payload = zlib.compress(raw.getvalue())
            chunk = struct.pack('>IB', len(payload) + 1, 2) + payload
            table = bytearray(8192)
            struct.pack_into('>II', table, (cx % 32) * 4, 0x201, 0x301)
            (region / f'r.{rx}.0.mca').write_bytes(table + chunk.ljust(4096, b'\0') * 2)
        expected = dict(chunks=2, roads=0, signs=2, treads=6)
        self.assertEqual(check.scan(self.root, walked), expected)
        with ThreadPoolExecutor(max_workers=1) as pool:
            self.assertEqual(check.scan(self.root, walked, pool), expected)

    def test_classic_forge_keeps_its_floor_outside_level(self):
        region = self.root / 'region'
        region.mkdir()
        nbt = check.nbtlib
        data = nbt.File({'Level': nbt.Compound({
                             'TerrainPopulated': nbt.Byte(1),
                             'TileEntities': nbt.List([nbt.Compound({'id': nbt.String('fourwindsroadworks:waypost')})])}),
                         'fourwindsroadworks:road_ground': nbt.Compound({'floor': nbt.IntArray([90, 91])})})
        raw = io.BytesIO()
        data.write(raw)
        payload = zlib.compress(raw.getvalue())
        chunk = struct.pack('>IB', len(payload) + 1, 2) + payload
        table = bytearray(8192)
        struct.pack_into('>I', table, 0, 0x201)
        (region / 'r.0.0.mca').write_bytes(table + chunk.ljust(4096, b'\0'))
        self.assertEqual(check.scan(self.root, None), dict(chunks=1, roads=0, signs=1, treads=2))

    def test_classic_sign_only_counts_on_legacy_fabric(self):
        for loader in ('forge', 'legacy-fabric'):
            for signs in (0, 1):
                row = dict(server=loader + '-1.12.2', fail=[], warn=[], require_treads=True)
                result = dict(done_s=1, chunks=576, treads=0, signs=signs)
                check.check_chunks(row, result, '1.12.2', 2, 'new')
                self.assertEqual(bool(row['fail']), loader == 'forge' or not signs)

    def test_palette_or_signs_alone_cannot_prove_a_road(self):
        old = self.launch
        self.launch = lambda *a, **kw: dict(old(*a, **kw), treads=0)
        for quick in (True, False):
            self.args.quick, self.args.walk, self.args.cache_controls = quick, not quick, None
            row = self.profile('empty-' + str(quick))
            self.assertEqual(row['verdict'], 'WARN')
            self.assertIn('no generated road treads', ' '.join(row['warn']))

    def test_required_road_treads_must_be_in_the_candidate_save(self):
        normal = self.launch
        self.args.require_treads = True
        self.args.cache_controls = None

        def missing_road(row, source, work, loader, mc, mod, *rest, **options):
            result = normal(row, source, work, loader, mc, mod, *rest, **options)
            if mod == self.new:
                result['treads'] = 0
            return result

        for quick in (True, False):
            self.args.quick, self.args.walk = quick, not quick
            self.launch = normal
            self.assertEqual(self.profile('present-' + str(quick))['verdict'], 'OK')
            self.launch = missing_road
            row = self.profile('missing-' + str(quick))
            self.assertEqual(row['verdict'], 'FAIL')
            self.assertIn('no generated road treads', ' '.join(row['fail']))

    def test_short_walk_targets_generated_roads(self):
        for mc, tfc, first in [('1.16.5', False, 5), ('1.18.2', True, 1), ('1.20.1', True, 18),
                               ('1.21.1', False, 1), ('1.21.1', True, 7), ('26.3', False, 18)]:
            self.assertEqual(check.quick_start(mc, tfc, 2), first)
            self.assertEqual(check.quick_start(mc, tfc, check.STRIPS), 0)

    def test_full_length_quick_walk_uses_normal_start(self):
        self.args.quick, self.args.walk, self.args.cache_controls = True, False, None
        self.args.strips = check.STRIPS
        self.assertEqual(self.profile('long')['verdict'], 'OK')
        self.assertEqual(self.calls[0][1]['first_strip'], 0)


if __name__ == '__main__':
    unittest.main()
