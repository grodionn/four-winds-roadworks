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

These commands target NeoForge 1.21.1. The 26.3 projects need JDK 25 and build with `ports/gradle9/gradlew -p ports/<loader>-26.3 build`; their `runClient` task opens a world saved as `run/saves/wayposts` when there is one. The [loader build table](ports/README.md) lists the Gradle project, toolchain and saved-world checks for each port. The JAR is written to `build/libs/` in the selected project. To try the TFC preset, use the JAR in a separate Minecraft 1.21.1 NeoForge instance with TerraFirmaCraft and its dependencies. For unattended client tests, set the **Master Volume** in the test instance to zero before launch.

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

With release `0.2.0`, the loader displays `0.2.0+mc1.20.1` on Minecraft 1.20.1. GitHub uses one tag, `v0.2.0`, for all builds.

1. Update `modVersion` and [the changelog](CHANGELOG.md). Build every project in the [loader table](ports/README.md) from the same commit.
2. Run `python tools/package_release.py` with Python 3.11 or later. It checks the packaged versions, licences, loader descriptors, mixins and assets. The JARs and `SHA256SUMS.txt` appear in `build/distributions/v<version>/`.
3. Create a draft GitHub release for the tested commit, attach those files and review the list against the loader table. When publishing on CurseForge, upload each JAR separately for its own Minecraft version and loader. Fabric API is required on Fabric 1.16.5 and later. TerraFirmaCraft is optional on the builds listed in the table. The [project description](docs/curseforge.md), [512-pixel cover](art/four-winds-preview.png) and [gallery](docs/gallery) are ready to use on the project page.

## Working on generation

`RoadNetwork` decides where the roads go. It predicts villages and landmarks from the seed's structure placements and puts a crossroads in every 640-block square of open country, close to the spawn in the square that holds it. Each place is linked to its natural neighbours, a place cut off from all of them to the nearest one it can reach, and a village road heading for a crossroads ends where it meets that crossroads' trunk road. `RoutePlanner` lays each link with an A* search, first on a 64-block lattice and then on a 16-block one along that line. Each block of road costs more the steeper it is, water and the start of every bridge cost much more, and the line is cut into legs that each run along one axis. `GroundSurvey` reads the undecorated ground from the world generator, so no chunk waits for its neighbours. `ColumnDensity` caches the generator parts that depend on X and Z alone while one column is sounded, `HeightMemo` remembers the generator's column heights while a village layout is predicted, and the survey fills its scratch chunks only from a little below sea level, going deeper where the ground does. All three give the same answers as the generator itself. A few low-priority planner threads plan a tile's links side by side. A link comes out the same whichever thread plans it, and the generator's lake feature is kept off planned roads, so a road never depends on whether the lake beside it was placed first. `RouteSurvey` works out a route's grade, bridges and finish once, a stretch at a time, and every chunk the route crosses reads the same answer. `RoadFeature` writes the blocks. `RoadFinish` sets the surface and width along each route, so the paving beside a bridge or crossroads drops by at most one grade every ten blocks. `RoadsideFurniture` plans the fences, walls, milestones and village gates from the same survey. The grade eases toward the ground, so a road crosses a hollow on an earth bank and a hill in a cutting. A link that would still need a deep cutting or a high bank is not built, and the destination network does not use the tunnel and coastal pier classes in [the roads package](src/main/java/dev/fourwinds/roads). [RoadLayoutCheck](src/test/java/dev/fourwinds/roads/RoadLayoutCheck.java) exercises the route planner round lakes, hills and ridges, how the grade follows the ground, the lane surface, widths, bridge seats and harbour spacing during the build. The 1.16.5 and 1.12.2 builds keep the earlier grid from `RoadLayout` and `ports/legacy-common`.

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

## Working on structures and art

- [Waypost models](models/README.md) open in Blockbench. Their vanilla and TFC exports live under `src/main/resources/assets/fourwindsroadworks/models/block/`.
- [The lighthouse drawing](tools/draw_lighthouse.py) generates both block palettes. Run `python tools/draw_lighthouse.py` after editing the drawing and include the updated NBT templates. [Full in-game ports](schematics) are also available for use with a structure block.
- [The cover frame](art/README.md) is shared by the Grodion's series.
