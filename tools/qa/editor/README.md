# Road Editor integration check

This check drives the installed NeoForge 1.21.1 client through two disposable worlds. It uses a separate Java agent to call the editor and inspect its queues and caches. The mod JAR is copied unchanged.

## Run

Use JDK 21 and Python 3.11+. From the repository root, choose a directory that does not yet exist, then supply the game JAR to test.

```sh
python tools/qa/editor/prepare.py path/to/new-profile path/to/four-winds-roadworks-1.21.1-neoforge-0.7.2.jar
```

Pass `--jdk path/to/jdk-21` if the compiler and JAR tool are outside your PATH. The script creates a fresh muted profile with English controls, a 1280 × 720 window, GUI scale 2 and a single mod. It prints the mod fingerprint and the JVM argument for the agent.

1. Point a NeoForge 1.21.1 test installation at this profile. Use the profile for both the process working directory and the game directory. The check was exercised on NeoForge 21.1.248.
2. Add the printed `-javaagent` argument to this installation only. Use `-XX:ActiveProcessorCount=4` to repeat the two-worker case. Keep the default road settings and the agent JAR outside `mods`.
3. Launch the client. Leave the inputs untouched until it quits. The agent requires the disposable profile marker and refuses a pre-existing saves directory. Each retry needs a fresh profile.
4. After a clean client exit, run the verifier from the repository root. A client exit alone cannot certify the assertions.

```sh
python tools/qa/editor/verify.py path/to/new-profile
```

Keep `editor-check.log`, `SHA256.txt` and the game log with the result. A timeout or a failed check needs its original log preserved. If the game changes its method names or the reference seed changes its roads, inspect the fixture and the saved plan before updating expectations.

## Optional waypost motion check

Pass `--wayposts` to the preparation script to check the client after the second world opens. The agent attaches 16 nearby and 16 distant test sign entities to the live client level without placing any blocks. Across 20 different game ticks it checks finite angles, frame buffer reuse and identical results on repeated calls within a tick. This checks the motion code. Measuring frame times around a village requires a separate rendered scene.

## Optional five-minute idle check

Pass `--idle-asm path/to/asm-9.x.jar` to the preparation script. Use the core ASM JAR from the NeoForge installation. It must be visible to the agent at launch through the loader's module path. The default check has no ASM dependency.

The agent adds a counter to the loaded copy of `PreviewScreen.upload`. It requires at least one completed upload before the wait. During five minutes the count must stay fixed and minute samples must show an empty worker queue and no active pool jobs. The log includes heap usage and per-thread CPU time when available. The agent then pans into new terrain, checks for another upload and returns before testing edits. The counter measures completed map uploads. It cannot measure total GPU work. The mod JAR on disk stays unchanged.

## What the check proves

- On seed `38473917` two adjacent real tiles must have a shared road and at least one road unique to the second tile. A separate unstarted session reads these tiles from the same game level. Only the off-screen filler entries and a distant visible guard are synthetic. Each cache separately reaches its retention threshold and exceeds it by one. The check calls the real eviction method and asserts the exact retained count, visible data, shared and removed routes. Re-reading the evicted tile must reproduce every terrain sample, pixel and route signature.
- The live editor adds a path and tries short, long and wet endpoints. The existing input checks exercise both allowed length limits. A cut is undone with an old publication blocked on the session monitor. A worker barrier makes the new queue observable before another publication can hide a stale one. The check compares the disk edits across undo and redo, changes the new path to a track, restores the original and adds a road from a village.
- The spawn tool moves home. Export and readback check the seed, chosen spawn, road edits and presence of settings. A second export must preserve the file and modification time.
- Back and Create run with new work queued. A late publication must be ignored after shutdown. The old session's worker pool must terminate. Back must discard the temporary world while preserving the export. A second world on seed `38473918` must open with empty edits, keep its own cut through Create and load the player. The verifier checks the remaining files after shutdown.

The barrier deliberately delays work and the cache fixture reuses data under synthetic keys. Use the [performance protocol](../../../docs/testing.md#how-to-compare) separately for real travel, memory and frame timing.
