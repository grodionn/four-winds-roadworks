"""Exercise the game test reporters with disposable input, without starting a JVM."""
import hashlib
import io
import json
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from qa.editor.verify import verify
from qa.gameplay import run


class HarnessChecks(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def test_idle_mode_rejects_an_ordinary_run(self):
        (self.root / "editor-check.idle").touch()
        (self.root / "editor-check.log").write_text("10 COMPLETE\n", encoding="utf8")
        with self.assertRaisesRegex(ValueError, "idle samples"):
            verify(self.root)

    def test_waypost_mode_rejects_an_ordinary_run(self):
        (self.root / "editor-check.wayposts").touch()
        (self.root / "editor-check.log").write_text("10 COMPLETE\n", encoding="utf8")
        with self.assertRaisesRegex(ValueError, "waypost motion"):
            verify(self.root)

    def test_editor_needs_a_complete_run_and_the_expected_outputs(self):
        files = {
            'editor-check.log': '10 COMPLETE\n',
            'mods/game.jar': 'qa',
            'SHA256.txt': hashlib.sha256(b'qa').hexdigest() + '  game.jar\n',
            'config/fourwindsroadworks/plans/test.roadplan':
                'plan 1\nseed 38473917\nedit path 0 0 to 25 0\nedit path 25 0 to 60 0\nspawn 1 0\n',
            'saves/world/level.dat': 'test',
            'saves/world/data/fourwindsroadworks/edits.txt': '# test\ncut link 1 2 3 4\n'
        }
        for name, text in files.items():
            p = self.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text, encoding='utf8')
        with redirect_stdout(io.StringIO()):
            verify(self.root)
        for name, bad in [('editor-check.log', '1 OPEN\n'), ('editor-check.log', '1 FAIL test\n10 COMPLETE\n'),
                          ('mods/game.jar', 'wrong build'), ('mods/extra.jar', 'second mod'),
                          ('config/fourwindsroadworks/plans/test.roadplan', 'plan 1\nseed 38473918\n'),
                          ('saves/world/data/fourwindsroadworks/edits.txt', 'cut x\npath old-world\n')]:
            with self.subTest(file=name):
                path = self.root / name
                path.write_text(bad, encoding='utf8')
                with self.assertRaises(ValueError):
                    verify(self.root)
                if name in files:
                    path.write_text(files[name], encoding='utf8')
                else:
                    path.unlink()

    def test_tick_percentiles_use_individual_phases_and_nanoseconds(self):
        f = self.root / 'ticks.csv'
        records = [f'walk,{i},{i * 1000000},0\n' for i in range(100, 0, -1)]
        f.write_text('phase,tick,event_ns,chunk_loads\nidle,0,550000,1\n' + ''.join(records))
        values = run.measurements(f)
        self.assertEqual(values['walk'], dict(ticks=100, p95_ms=95, p99_ms=99, over_50_ms=50, chunk_loads=0))
        self.assertEqual(values['idle']['p95_ms'], 0.55)
        self.assertEqual(values['idle']['chunk_loads'], 1)

    def test_server_evidence_classifies_failures_and_preserves_reload(self):
        server = self.root / 'server'
        server.mkdir()
        (server / 'eula.txt').write_text('eula=true\n')
        jar = self.root / 'game.jar'
        jar.write_bytes(b'test')

        def build(source, game, work, jdk):
            (work / 'mods').mkdir()
            (work / 'mods' / game.name).write_bytes(game.read_bytes())
            return '@stub'

        def launch(cmd, cwd, stdout, **kwargs):
            phase = 'create' if '-Dfourwinds.check=create' in cmd else 'reload'
            if case == 'timeout':
                raise subprocess.TimeoutExpired(cmd[0], 1)
            if case == 'finding' and phase == 'create':
                stdout.write(b'[gameplay] FINDING bonus\n')
            if case == 'assertion':
                stdout.write(b'[gameplay] FAIL expected a map\n')
            if case != 'missing':
                stdout.write(f'[gameplay] COMPLETED {phase}\n[gameplay] STOPPED {phase}\n'.encode())
            keys = ['idle', 'walk', 'mounted', 'rammer', 'map', 'track', 'disabled']
            if phase == 'create' and case not in ('no_modes', 'baseline'):
                keys.extend(['straight', 'obstacles', 'pits', 'crossing', 'grief'])
            if case == 'no_grief' and phase == 'create':
                keys.remove('grief')
            if case == 'partial':
                keys.remove('walk')
            rows = ''.join(f'{k},1,1200000,0\n' for k in keys)
            (cwd / f'{phase}-ticks.csv').write_text('phase,tick,event_ns,chunk_loads\n' + rows)

        for case, status in [('ok', 'passed'), ('finding', 'failed'), ('assertion', 'failed'),
                             ('missing', 'incomplete'), ('partial', 'incomplete'), ('no_modes', 'incomplete'),
                             ('no_grief', 'incomplete'),
                             ('baseline', 'passed'), ('timeout', 'incomplete')]:
            work = self.root / case
            args = ['run.py', '--work', str(work), '--server', str(server), '--jdk', 'none', '--jar', str(jar)]
            if case == 'baseline':
                args.append('--baseline')
            with self.subTest(case=case), patch.object(sys, 'argv', args), patch.object(run, 'build', build), \
                    patch.object(run.subprocess, 'run', launch), redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                if case == 'timeout':
                    with self.assertRaises(subprocess.TimeoutExpired):
                        run.main()
                else:
                    self.assertEqual(run.main(), {'passed': 0, 'failed': 1, 'incomplete': 2}[status])
                report = json.loads((work / 'report.json').read_text())
                self.assertEqual(report['status'], status)
                if case == 'finding':
                    self.assertIn('STOPPED reload', report['reload']['checks'])


if __name__ == '__main__':
    unittest.main()
