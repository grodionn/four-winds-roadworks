# Choosing tests for a change

Before editing game code, write down the player action, the result that must stay true and one case likely to break it. For a bug, reproduce it on the old build first if possible. Keep the smallest repeatable check. For an optimization, also name the cost you expect to reduce and a second cost that could rise. Take the baseline before changing the code.

## Where to test

- **Pure logic.** Put a deterministic case in [the road checks](../src/test/java/dev/fourwinds/roads) or [the legacy checks](../ports/legacy-common/src/test/java/dev/fourwinds/roads). Verify that the matching [Gradle entry point](../gradle/checks.gradle) calls it. For a fast path, compare against a simple reference and count work such as probes, lookups or uploads. Keep machine-dependent timings out of assertions.
- **Minecraft state.** Use the real client, dedicated server or [saved world](../ports/README.md#field-checks) for interactions with the loader, rendering, worker lifetime or persistence. Record the steps and expected outcome when automation is missing.
- **Repeated or expensive work.** Measure changes to work per frame, tick, tile, link, column or chunk, including queues, caches and startup. Use the affected rows below. A documentation edit needs the README review and a link check. A translation needs the language and in-game layout checks.

Every build runs `checkRoads` with assertions. Minecraft 1.16.5 runs `LegacyRoadsCheck`. The 1.16.5 `checkNetwork` task and `checkRoads` from 1.18.2 onward run `RoadLayoutCheck`. The [build workflow](../.github/workflows/build.yml) also runs the Python checks once. To repeat those locally with Python 3.11+ and `nbtlib`, run the following from the repository root.

```sh
python -m unittest discover -s tools -p "test_*.py"
```

Start from existing coverage. `RoadLayoutCheck` calls the raster, terrain, concurrent planning, settings and save checks. `PreviewSaveCheck` deliberately feeds malformed plans to the reader. Warnings for its temporary `broken.roadplan` are expected. `RouteStabilityCheck` checks fixed routes on synthetic terrain, including a reversed work queue. The legacy checks include the village approach in both chunk orders.

For a real session use the [Road Editor client check](../tools/qa/editor/README.md) or the [dedicated server gameplay check](../tools/qa/gameplay/README.md). Both use NeoForge 1.21.1. Keep the test agent and helper mod in their disposable test directories. Run the client verifier after shutdown and keep the server report even if a gameplay assertion fails. The editor uses two real tiles with synthetic distant entries to exercise the eviction boundary. Measure a long session over new terrain separately.

## What to exercise

These are test scenarios. The build covers only part of them. Start with the rows the patch can affect, including shared code and version overrides. Follow the full [release checks](../CONTRIBUTING.md#checks-before-a-release) before publishing.

| Change | What must stay true | What to measure |
| --- | --- | --- |
| Editor opening and rendering (`WorldPreview`, `PreviewCore`, `PreviewTerrain`, `PreviewRoads`) | Same first usable map, routes and destinations. Pan across zero, zoom, resize, select and clear a road. Compare pixels with fresh buffers. A settled view needs no repeated terrain upload. | Time and CPU to the same readiness point, frame times during motion, bytes allocated per frame and texture uploads. |
| Edits and worker lifetime | Add from a village, reshape, reject an invalid edit, undo and redo. Change settings while a plan runs. Only the latest plan may publish. Try Back and Create while busy and after settling. Reopen a different seed and check edits, settings and saved files. | Input to updated view, pending jobs, preview thread CPU at rest and surviving session workers after close. |
| Plan files and save safety (`RoadPlans`, `WorldPreview`) | Export and reopen a plan. Check its seed, spawn, settings and edits. Reject a wrong seed. In disposable fixtures, prove that cancelling a new preview preserves existing saves, region files and player data. | Correctness first. Measure load and save time for a large plan if parsing or file access changes. |
| Terrain and caches (`Column`, `GroundSurvey`, `RoadVersion`) | Compare wet-only then full height and the reverse with the reference height and water flag. A dry-only answer must never stand in for a height. Include concurrent requests, negative heights, the sea level boundary, caves, missing samples and custom terrain. | Probe count, cache misses, CPU and allocations for cold and repeated queries. |
| Routes (`Places`, `RoadNetwork`, `RouteSearch`, `PlanningJobs`) | Repeat with different worker counts and chunk order. Compare route fingerprints and network dumps. Cover a shore, bridge, fork and village gate. Never refresh a fingerprint to hide a change in a patch release. | Planning time per link, longest waits, repeated planning and time to first map. |
| Chunk placement and saves (`RoadFeature`, `RoadData`) | Check a road, an empty chunk, disabled generation and an old/new chunk boundary after reload. Compare tread coordinates, materials, supports and signposts. Check for empty surface tags and duplicate placement. | Server startup, total walk, worst strip, allocation and GC pauses. Separate new terrain from revisiting saved chunks. |
| Normal play (`RoadPace`, `RoadLaying`, `RoadMaps`, `WaypostMotion`) | Stand still, cross and leave a road on foot and mounted. Use a rammer, pass a group of signs and buy a map. Repeat with server shutdown during painting. Check bonus removal, map contents and cleanup. | Server tick p95/p99, frame times near signs, queued work and unexpected chunk loads. Compare with the feature off where available. |

## Forest clearance on 1.21.1

Generate two fresh Overworld saves with the default roads on seed `-2978297211422994489`, one before and one after the change. Load both rectangles with `forceload add -496 -336 -369 -145` and `forceload add -800 -336 -673 -145`. Wait for the chunks to finish, save and stop. Run `python tools/check_forest.py BEFORE AFTER` with the two world directories. Repeat in the opposite loading order when changing cross-chunk cleanup.

At X −438 Z −241 and X −441 Z −249 the road crosses the stems of two giant red mushrooms. Check for detached panels as well as their flat tops. At X −742 Z −224 a birch grows right at a chunk boundary. Check for open passage, foliage facing the road and an intact trunk. Inspect adjacent trees, persistent leaves, waterlogged leaves and protected structures separately. Compare the network dumps as well as the saved road floors. Use fresh chunks for each run.

On the NeoForge 1.21.1 TerraFirmaCraft 4.2.16 server, use seed `38473917` and `forceload add -1920 2336 -1793 2527`. Run `python tools/check_forest.py --tfc BEFORE AFTER` on the saved worlds. Inspect the crown above X −1822 Z 2467 up to Y 90 and verify that the leaf at the top of the felled pine has gone.

## Editor checks that need a real session

1. **Idle.** Wait for the map and all visible work to settle. Leave the same view untouched for five minutes. Sample worker CPU, pending jobs, uploads and heap each minute. Workers should wait until new input. Pan into unseen terrain and check that work resumes.
2. **Active use.** Spend five minutes panning into new territory, zooming, editing and undoing. Return to the same view between cycles. Compare memory after collection and outstanding work over time. A single heap peak cannot establish a leak.
3. **Eviction.** Drive either `groundTiles` or `plannedTiles` past `WorldPreview.Session.KEEP_TILES` (currently 1,280) with off-screen entries. Record counts before and after `letGo` and verify a distant entry was removed. Visible tiles and routes shared with a retained tile must survive. Revisit the evicted area and compare with a fresh view. If nothing was evicted, mark this case untested. A large visible set can exceed the threshold.
4. **Cancellation.** Hold an old job until the next plan is active, then let it finish. Check which plan is displayed and saved. On close, let in-flight work finish and verify that the old session stops publishing, releases the world and leaves no growing set of workers. Repeat the open/close cycle.

Use a controlled completion order for a regression test. A fixed sleep cannot prove that a race or cache boundary was exercised.

## How to compare

Use A for the baseline and B for the candidate.

To investigate a player report, first reproduce the same action and duration. In ordinary play, compare a clean profile, the mod alone and the affected modpack where available. For a startup complaint, also try the same build with `previewNewWorlds=false` to isolate the editor. Keep these controls separate from comparisons inside the editor.

**Client.** Match instrumentation, seed (`38473917` by default), scene, input, settings, FPS cap, window size and foreground state. Use a fresh process and disposable world each time. Warm up each build once, then run at least three times each, for example A B B A A B. A repeatable motion is 512 blocks east and back over eight seconds, zoom out to a 4,096-block span for three seconds, then restore the view. Keep opening, motion, settling and idle separate.

Report the median and range of runs per phase on each device. Include frame p95/p99 and frames over 50 ms per minute for motion. Label input intervals separately from frame times. For sustained load, record process CPU seconds per wall second, heap after GC and resident memory where available. Temperature and GPU claims require sensor readings. Start with the affected machine, then repeat on a laptop with integrated graphics and a desktop where available. Changing the JVM processor count tests scheduling on the same device.

**Server.** Use the [sequential release command](../CONTRIBUTING.md#checks-before-a-release) with fresh worlds, no mod, A and B. The default walk covers 20 strips of 96 chunks from 1.16.5 onwards. Keep dumps and verbose profiling in separate runs. `--quick` and parallel jobs establish compatibility only. Check both generators on 1.16.5 and each supported TerraFirmaCraft preset for shared terrain changes.

**Saved output.** Compare the same coordinates on the same preset. Confirm a road actually generated there. If a strip is empty, find a populated one and record its offset. Matching network files and totals can still hide displaced blocks. When output varies, repeat A against A and B against B, keep the differing coordinates and report any unexplained differences.

On 1.16.5 and later, compare two closed worlds with [the saved road checker](../tools/check_road_changes.py). The four numbers are inclusive **chunk** coordinates. For example, this reads strips 18 and 19 on the default 26.x test seed with spawn at block (−512, −288).

```sh
python tools/check_road_changes.py path/to/world-A path/to/world-B --chunks 125 -24 140 -13
```

The report lists changed tread coordinates, changed block types at shared coordinates, moved signposts and counts of empty surface tags. Only `MATCH` returns zero. `NO_ROAD` means this sample cannot demonstrate equivalence. To reconstruct a walk from `results.jsonl`, divide each spawn coordinate in `at` by 16 and round down. Add `13 + 8 * first_strip` to X and subtract 6 from Z. Each strip adds 8 chunks east and spans 12 chunks south. A full walk starts at strip zero.

On Minecraft 1.21.1 the server checker waits for three points in the final strip to unload after removing its tickets, then flushes the save. This happens outside the walk timer. A completed check requires a successful save after the stop command. Preserve shutdown timeouts and earlier attempts even if a later attempt passes.

## How to report the result

- A broken invariant, crash or hang needs investigation even if a timing improved. Retain the first failed log alongside any retry.
- The server checker repeats a walk over 15% slower than A. Persistent slowdowns, road count changes over 5% and empty walks are warnings to explain under the release rules. These thresholds apply to the server report only.
- For client timings, compare the change with run-to-run variation. If the direction reverses with order or the difference is lost in the spread, mark it inconclusive and repeat. Report a repeatable slowdown in any phase separately. Limit claims to the devices and scenarios measured.

For a measured change, include the following in the PR or a linked report.

- Scenario, expected result, observed result and tests still missing
- A/B commits or JAR hashes, Minecraft, loader, JDK, hardware, power mode, seed and settings
- Per-phase measurements with units, raw logs or CSV files, and a verdict for each phase (improved, unchanged within noise, slower or inconclusive)
