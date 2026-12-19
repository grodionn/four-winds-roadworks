# Working on Four Winds

You can open an issue or pull request in English or Russian. For a small fix, a PR with a clear description is enough. For a new structure or a change that reroutes the main roads, an issue with a sketch or a pair of coordinates gives us somewhere to discuss the design first.

## Ways to help

- **Walk a road.** A picture from the approach to a broken bridge or a blocked tunnel can show what a map misses. Include the world preset and whatever coordinates you have in a [generation report](https://github.com/grodionn/four-winds-roadworks/issues/new?template=worldgen.yml). For startup failures or mod conflicts, use the [compatibility form](https://github.com/grodionn/four-winds-roadworks/issues/new?template=compatibility.yml).
- **Translate a waypost.** Copy [the English labels](src/main/resources/assets/fourwindsroadworks/lang/en_us.json) to a file named for your Minecraft locale in the same folder. Keep the keys and the `%s` in the distance label. Check the longest destination on a sign in-game. Both 1.12.2 builds convert these files to the older language format.
- **Photograph a route.** The [gallery](docs/gallery/README.md) gives the seed it was shot on. For a new shot, hide the HUD, switch the game language to English if a sign is visible, and include the seed, coordinates, mod version and any shaders you used.

## Run it locally

Install a **JDK 21** and clone the repository. The wrapper downloads Gradle and NeoForge on the first run.

| Task | Linux / macOS | Windows PowerShell |
| --- | --- | --- |
| Compile, check the road layout and package the mod | `./gradlew build` | `.\gradlew.bat build` |
| Start a vanilla-terrain development client | `./gradlew runClient` | `.\gradlew.bat runClient` |
| Start a development server | `./gradlew runServer` | `.\gradlew.bat runServer` |

These commands target NeoForge 1.21.1. The 26.x projects need JDK 25 and build with `ports/gradle9/gradlew -p ports/<loader>-<minecraft> build`; their `runClient` task opens a world saved as `run/saves/wayposts` when there is one. The [loader build table](ports/README.md) lists the Gradle project, toolchain and saved-world checks for each port. The JAR is written to `build/libs/` in the selected project. To try the TFC preset, use the JAR in a separate Minecraft 1.21.1 NeoForge instance with TerraFirmaCraft and its dependencies. For unattended client tests, set the **Master Volume** in the test instance to zero before launch.

## From a fork to a pull request

1. Fork the project on GitHub and clone your fork. In the clone, run `git remote add upstream https://github.com/grodionn/four-winds-roadworks.git`.
2. Start your change from the current main branch with `git fetch upstream` followed by `git switch -c fix/bridge-landing upstream/main`. Use a branch name that fits your change.
3. Make the change and run the build. For a terrain change, generate fresh chunks on the same seed in vanilla and TFC. Approach the site in-game at road level and look across the chunk boundary.
4. Commit and push your branch with `git push -u origin HEAD`. Open a pull request against `grodionn/four-winds-roadworks:main`. Describe what changed and how to see it. Include before and after screenshots for a visual fix.

The GitHub Actions workflow runs the build and layout checks on pull requests. If a runner is unavailable, run the same build on the proposed commit and record the result in the PR. Maintainers review the change under **Files changed** and use **Squash and merge** to bring it into `main`.

Grodion’s code and original artwork are available under the [MIT licence](LICENSE). Keep the copyright and licence notice when distributing a fork. The Gradle wrapper retains its [Apache 2.0 licence](gradle/wrapper/LICENSE).

## Checking the READMEs

After every patch, read [README.md](README.md) and [README.ru.md](README.ru.md) against the change. Check the affected gameplay details, supported versions, dependencies, commands and links. If both still match, leave them as they are. If something changed, correct just the affected passage in each language, using the same plain language as the surrounding text.

## Release versions

All loaders share `modVersion` in `gradle.properties`. Bump the number once per published update, and use the Git commit to identify development builds in between. Several fixes can ship together. A change to the README or gallery alone keeps the current number.

- **Patch** (`0.1.0 → 0.1.1`) for fixes that preserve existing saves and supported integrations. Examples include a blocked bridge landing, a missing model or a JAR that the loader rejects. A fix for one loader still uses the shared release number.
- **Minor** (`0.1.2 → 0.2.0`) for a new structure, a new supported platform or a redesign of the road network. During `0.x`, an incompatible change also needs a minor release and an upgrade note in the changelog.
- **Major** starts at `1.0.0` when we commit to a stable save format and integrations. After that, a change that breaks either requires the next major version.

With release `0.3.0`, the loader displays `0.3.0+mc1.20.1` on Minecraft 1.20.1. GitHub uses one tag, `v0.3.0`, for all builds.

1. Update `modVersion` and [the changelog](CHANGELOG.md). Build every project in the [loader table](ports/README.md) from the same commit.
2. Run `python tools/package_release.py` with Python 3.11 or later. It checks the packaged versions, licences, loader descriptors, mixins and assets. The JARs and `SHA256SUMS.txt` appear in `build/distributions/v<version>/`.
3. Go through [the checks before a release](#checks-before-a-release) with those JARs. Publish nothing until every build passes.
4. Create a draft GitHub release for the tested commit, attach those files and review the list against the loader table. When publishing on CurseForge, upload each JAR separately for its own Minecraft version and loader. Fabric API is required on Fabric 1.16.5 and later. TerraFirmaCraft is optional on the builds listed in the table. On 1.18.2 and later, list as optional dependencies the structure and biome mods whose places or biomes the roads use, under each mod's project for that loader. The [project description](docs/curseforge.md), [512-pixel cover](art/four-winds-preview.png) and [gallery](docs/gallery) are ready to use on the project page.

## Quick checks during development

Before changing the code, [choose a regression test and any performance measurements](docs/testing.md). Include the result and any gaps in the pull request.

For a change to road generation, start with the affected builds. For example, this checks both 1.16.5 loaders at once:

```
python tools/check_servers.py --servers path/to/servers --new build/distributions/v<version> --work path/to/quick --only 1.16.5 --jdk 8=... --quick --jobs 2 --resume
```

Each server starts once. From 1.16.5 onwards it runs the rammer checks and loads two strips of 96 chunks in the same world. The short walk starts near a known road for each preset on the test seed. The checker records the strip offset and warns if it finds no generated road treads, even when the terrain contains paving materials. Minecraft 1.12.2 checks startup and the saved spawn area. Use `--strips` for a longer walk. Each concurrent JVM may use up to 4 GiB of heap. The report updates as profiles finish.

To check every candidate JAR after a fix, use a fresh work directory and walk all 1,920 chunks per profile in the same run as the rammer checks. On 26.x the checker waits for the rammers to finish before starting the walk. Each step releases only its own chunks, leaving other forced areas intact. On 1.12.2 the checker reads the spawn after the server saves the world on shutdown. Sending `save-all flush` over RCON on that version can race the server tick.

```
python tools/check_servers.py --servers path/to/servers --new build/distributions/v<version> --work path/to/after-fix --jdk 8=... --jdk 17=... --jdk 21=... --jdk 25=... --quick --strips 20 --jobs 2 --resume
```

This checks gameplay and the saved chunks. For release timings, run the sequential comparison below with separate worlds for the controls.

To compare builds over the full 1,920 chunks during development, use the following command. Repeat it after an edit or interruption.

```
python tools/check_servers.py --servers path/to/servers --new build/distributions/v<version> --base path/to/v<last> --work path/to/comparison --only 1.16.5 --jdk 8=... --rammers --walk --resume
```

- `--resume` saves each completed stage with its log. Keep the same work directory. A changed JAR reruns the stages that use it. Changes to the server, seed, JDK, checker or walk parameters invalidate the affected measurements. A missing or edited log forces a rerun. The report labels reused timings. A walk over 15% slower than the last release still gets a fresh pair of runs.
- To run the candidate every time and share only the comparison worlds' measurements across work directories, use `--cache-controls path/to/cache` with a fresh work directory instead.
- To measure a release, use the command below with a fresh directory. Keep servers sequential for comparable timings. Once each server has stopped, the checker can read the saved chunks using up to four worker processes. It checks every chunk in the walk.

Run [the Python checks](docs/testing.md#where-to-test) to test the tools without starting Minecraft. The [client](tools/qa/editor/README.md) and [server](tools/qa/gameplay/README.md) scenarios run against packaged NeoForge 1.21.1 JARs.

## Checks before a release

Every published update, a patch included, goes through all of these checks, on every build in the [loader table](ports/README.md), one build after another. A change that looks like it touches one version can still break another, since most of the code is shared.

1. **Build and unit checks.** Build every project from a clean tree. Each build runs [the checks for its generators](gradle/checks.gradle). Minecraft 1.12.2 runs the legacy checks, 1.16.5 runs both the legacy and network checks, and later versions run the network checks including `RouteStabilityCheck`. A failed check stops the release.
2. **Packaging.** `python tools/package_release.py` must finish without errors.
3. **Real servers.** Run `tools/check_servers.py` with `--rammers --walk` against the JARs of the last release:

   ```sh
   python tools/check_servers.py --servers path/to/servers --new build/distributions/v<version> --base path/to/v<last> --work path/to/check-<version> --rammers --walk --jdk 8=... --jdk 17=... --jdk 21=... --jdk 25=...
   ```

   Use a clean server for each build and a TerraFirmaCraft server for each supported combination. The checker creates fresh worlds on seed 38473917 without the mod, with the last release and with the new build. From 1.16.5 onwards it also checks rammers, times a 2.5-kilometre walk east and counts road blocks and signposts in the saved chunks. On 1.12.2 it checks startup and the saved spawn area. Each result is `OK`, `WARN` or `FAIL` in `report.md`. If counts vary or a walk misses the roads, [compare the saved output](docs/testing.md#how-to-compare).
   - `FAIL` stops the release. It means the server did not start, a walk strip never loaded, the rammer check did not pass, or the mod logged an error that the last release did not.
   - Explain each `WARN` in the pull request before you publish. The walk can be more than 15 % slower than the last release even after a second run. The number of road blocks on the walk can differ from the last release by more than 5 %. The walk can also find no roads at all. A different road count is only right in a release that is meant to change the roads, and the changelog must then say so.
   - The class count shows which builds changed. A build of a frozen version, such as 1.12.2, must show no changed classes.
4. **Same roads in old worlds.** A patch release must leave existing worlds as they were. On 1.18.2 and later, write a `-Dfourwinds.dumpNetwork` file on the same seed with the last release and with the new build; the two must be the same byte for byte.
5. **Client.** When a change touches rendering, models, client mixins or translations, open a world on the oldest and the newest version of each loader. Look at a signpost, a rammer in hand and the rammer's overlay.
6. **READMEs.** Do [the README check](#checking-the-readmes).

## Working on generation

On 1.18.2 and later the code in [the roads package](src/main/java/dev/fourwinds/roads) works in four stages.

**Choosing the roads.** `Places` predicts villages and landmarks from the seed's structure placements and puts a crossroads in every 640-block square of open country, close to the spawn in the square that holds it. `RoadNetwork` links each place to its natural neighbours, and a place cut off from all of them to the nearest one it can reach. `LinkPlanner` settles where a link leaves and arrives. A village road heading for a crossroads ends where it meets that crossroads' trunk road. With `mergeRoads` enabled in the world settings a road that would run beside a greater road of the same place forks off it instead (`RoadForks`). A fork reads only the plans, so every chunk gets the same roads. `PlanningJobs` plans a tile's links side by side on a few low-priority threads. A link comes out the same whichever thread plans it.

**Drawing a line.** `RoutePlanner` lays each link. `RouteSearch` runs an A* search on a 16-block lattice. A link longer than 256 blocks is first searched on a 64-block lattice, and the fine search keeps close to that rough line. Both searches read the ground sampled by `SearchGround`. Each block of road costs more the steeper it is, and water and the start of every bridge cost much more. `RouteLine` smooths the result, `RouteCrossings` keeps it off the shore and takes it square across rivers, and the line is cut into legs that each run along one axis. A link that would need a deep cutting or a high bank is not built.

**Surveying it.** `GroundSurvey` reads the undecorated ground from the world generator, so no chunk waits for its neighbours. On 1.19.2 and later, `ColumnDensity` caches the generator parts that depend on X and Z alone while one column is sounded, `HeightMemo` remembers the generator's column heights while a village layout is predicted, and the survey fills its scratch chunks only from a little below sea level, going deeper where the ground does. All three give the same answers as the generator itself. `RouteSurvey` works out a route's grade, bridges and finish once, a stretch at a time, and every chunk the route crosses reads the same answer. The grade eases toward the ground, so a road crosses a hollow on an earth bank and a hill in a cutting. `BridgeSurvey` finds the crossings.

**Building a chunk.** `RoadFeature` runs when a chunk is decorated. `RoadCell` decides what belongs on each tile, `RoadPaving` lays it, `BridgeWorks` builds bridges and viaducts, `RoadVerges` grades the banks, and `Signpost` sets the signs. `RoadFinish` sets the surface and width along each route, so the paving beside a bridge or crossroads drops by at most one grade every ten blocks. `RoadsideFurniture` plans the fences, walls, milestones and village gates, and `RoadsideStop` the shelters and mounting steps. `RoadTerrain` reads and changes the ground, and `RoadBlocks` says what kind of block something is. `RoadClearance` tidies the road before the chunk is lit, after the neighbours have placed their trees. It also keeps the generator's lakes off planned roads, so a road never depends on whether the lake beside it was placed first.

[RoadLayoutCheck](src/test/java/dev/fourwinds/roads/RoadLayoutCheck.java) runs with every build. It exercises the route planner round lakes, hills and ridges, how the grade follows the ground, the lane surface, widths and bridge seats. The 1.12.2 builds keep the earlier grid from `RoadLayout` and `ports/legacy-common`, with checks of their own for its crossings, piers and harbours. The 1.16.5 builds run both sets of checks: they have the network for new worlds and the earlier grid for worlds made with 0.6.1 or older.

A refactoring must leave the roads where they were. Compare a `-Dfourwinds.dumpNetwork` file and a generated area from before and after, on the same seed. [RouteStabilityCheck](src/test/java/dev/fourwinds/roads/RouteStabilityCheck.java) also plans a fixed set of links across made-up country with every build and fails when any of them changes. A patch release must keep it passing, because chunks explored before the update would no longer meet the new ones. A release that is allowed to move roads records the new fingerprint and says so in the changelog.

The scripts in `tools/` can also inspect saved chunks. Install `nbtlib` in a Python environment, generate the area, then save and close the world before running a check. Pass the path to the world directory containing `level.dat`.

| Preset | Seed | Area to generate | Areas to check |
| --- | ---: | --- | --- |
| Vanilla | 38473917 | X −1088 to −944, Z 2573–2717: a lane over a river bridge; and X −1161 to −1017, Z −1167 to −1023: a trunk road | X −1080 to −952, Z 2581–2709 and X −1153 to −1025, Z −1159 to −1031 |
| TFC | 38473917 | X −420 to −240, Z 1360–1500: a main road between two crossroads | The same area |

```sh
python -m pip install nbtlib
python tools/check_network_roads.py path/to/vanilla-world --control path/to/vanilla-control --area -1080 2581 -952 2709 --area -1153 -1159 -1025 -1031
python tools/check_network_roads.py path/to/tfc-world --control path/to/tfc-control --area -420 1360 -240 1500
```

The check finds the road in each area, makes sure dressed stone never meets bare earth on its surface, that every rail or wall beside it meets another post, and that no turf or rock is left hanging over the road or its verge. The control world is the same area generated without Roadworks. With it, the check ignores overhangs the terrain already had and tells village streets from road treads. To confirm that the roads do not depend on exploration order, generate the same area a second time in a different order and pass that world with `--other`.

Two JVM options help when a road is missing. `-Dfourwinds.timeLinks=true` prints the spawn the network is built round, then each link it plans with the time taken, and why a link was refused. `-Dfourwinds.dumpNetwork=X1,Z1,X2,Z2,file` writes every planned route in that square to a file; it plans the whole square at once, so keep it to a kilometre or two.

To investigate a floating dirt track, generate the same area twice with the same preset and modpack, leaving Roadworks out of the control world. This scans every full chunk touching the rectangle and reports the coordinates of unsupported treads.

```sh
python tools/check_track_support.py path/to/road-world --control path/to/control-world --area 322 672 451 768
```

To see a generated area from above, `tools/draw_map.py` draws it the way a world map mod would, from the block textures in the client jar and any mod jars you add; it also needs `numpy` and `Pillow`. With `--network` it draws the routes of a `dumpNetwork` file over the map, with a mark for each village, landmark and crossroads.

```sh
python tools/draw_map.py path/to/world map.png -1024 -1024 1024 1024 --jar ~/.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar --width 1600 --network network.txt
```

## Working on structures and art

- [Waypost models](models/README.md) are edited in Blockbench. Run `python tools/export_waypost.py` to update the game models.
- [The lighthouse drawing](tools/draw_lighthouse.py) generates the lighthouse of the 1.16.5 and 1.12.2 generators, with a TerraFirmaCraft Classic palette for 1.12.2. Run `python tools/draw_lighthouse.py` after editing the drawing and include the updated NBT templates. [Full in-game ports](schematics) are also available for use with a structure block.
- [The cover frame](art/README.md) is shared by the Grodion's series.
