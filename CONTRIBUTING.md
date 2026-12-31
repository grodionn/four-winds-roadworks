# Working on Four Winds

## Build one version

Run `./gradlew -q roadTargets` at the repository root. Pick the line for the loader and Minecraft version you want. For example, to work on Fabric 1.20.1, open [loaders/fabric/1.20.1](loaders/fabric/1.20.1) as a Gradle project. Run these commands from the repository root.

```sh
./gradlew -p loaders/fabric/1.20.1 roadSources
./gradlew -p loaders/fabric/1.20.1 build
python tools/package_release.py --project loaders/fabric/1.20.1
```

The first command lists the source folders. The second compiles the mod, runs the road checks and writes a JAR to that project's `build/libs/`. The third verifies the installable JAR and prints the path to a copy with its release filename. The root `build` task lists the builds and checks sources and translations. It produces no mod JAR.

| Minecraft | Gradle launcher | JDK to run Gradle | Other JDKs |
| --- | --- | --- | --- |
| 1.12.2 Forge | `./gradle/4/gradlew` | 8 | None |
| 1.12.2 Legacy Fabric | `./gradlew` | 21 | 8 to compile and run |
| 1.16.5 | `./gradlew` | 21 | 17 to compile, 8 to run the converted mod |
| 1.18.2, 1.19.2, 1.20.1 | `./gradlew` | 21 | 17 |
| 1.21.1 | `./gradlew` | 21 | None |
| 26.x | `./gradle/9/gradlew` | 25 | None |

On Windows use the corresponding `gradlew.bat` in the repository root, `gradle/4` or `gradle/9`. For 26.x, use the Gradle 9 launcher even when importing a project into an IDE. The Python tools require 3.11 or newer.

If you already have a NeoForge 21.1.267 client and server, you can compile 1.21.1 from their installed libraries. Point both paths at the directories containing `libraries/`. Use the launcher root for the client, even if the game profile lives elsewhere.

```sh
./gradlew --offline -p loaders/neoforge/1.21.1 -PneoForgeServer=/path/to/server -PneoForgeClient=/path/to/launcher assemble testClasses
```

## Find the code

Run `./gradlew -q roadSources -ProadFile=RammerItem` to see each implementation and which builds use it. Pass a repository-relative path to look up one file, or add `-p loaders/fabric/1.20.1` to ask just that project's compiler.

- [common/src/main](common/src/main) contains code and assets shared by all builds. Each build compiles the code against its own Minecraft classes.
- [minecraft](minecraft) holds game-specific code and resources. Paths under `shared/` are listed explicitly in [targets.json](gradle/targets.json). A folder name alone never enables a version.
- [loaders](loaders) contains the Gradle projects and the code that registers the mod with each loader. For example, Fabric's Mod Menu interfaces are needed to compile the settings button. Mod Menu supplies them at runtime.
- [common/src/test/java](common/src/test/java) contains the shared checks. Tests for one game or loader live with that version.

For a missing road, first check whether [network](common/src/main/java/dev/fourwinds/roads/network/SettlementLinks.java) picked the two villages as neighbours. Then follow the link through [route](common/src/main/java/dev/fourwinds/roads/route/RouteSearch.java). It looks for a path over the heights supplied by [terrain](common/src/main/java/dev/fourwinds/roads/terrain/Column.java). [RouteHeights](common/src/main/java/dev/fourwinds/roads/route/RouteHeights.java) sets the slope and [bridge](common/src/main/java/dev/fourwinds/roads/bridge/BridgeSurvey.java) looks for riverbanks.

If the line on the map looks right but the blocks in the world look wrong, start at [RoadGeneration.place](common/src/main/java/dev/fourwinds/roads/gen/RoadGeneration.java). Paving lives in `gen`, trees and lights in `roadside`, buildings in `structure` and signs in `travel`.

For a road built by a player, follow `RoadLaying.mark` into [RammerPath](common/src/main/java/dev/fourwinds/roads/rammer/RammerPath.java). For the map editor, start with [WorldPreview](common/src/main/java/dev/fourwinds/roads/preview/WorldPreview.java). The screens live in `client` and the world settings in `config`.

## A change from start to finish

1. For work on the next version, start from its development branch, such as `0.8.1/dev`. For a fix to the current release, start from `main`. Create a short branch for one change with `git switch -c fix/bridge-landing`. Keep file moves separate from generator changes.
2. Reproduce the problem. For terrain, record the loader, game and mod versions, world preset, seed, coordinates and relevant mods. Use fresh chunks on both runs.
3. Add a check that fails before the fix. Run `./gradlew check` and build each affected project. For a file move, check the builds that used both the old and the new path. Review `git diff --check` and the diff itself before committing.
4. Open a pull request back to the branch you started from. Describe the change a player will see, how you checked it and what you couldn't test. For a change to appearance include matching screenshots.
5. Delete the short branch once the change is merged. Bring fixes from `main` into the development branch before the next release. Merge that branch into `main` when the release is ready, then delete it.

## What to test

[checkRoads](gradle/checks.gradle) runs the Java checks directly. The Fabric builds for 26.3 and 26.4 also run `checkSurveyDensity` to compare point queries with the seeded Minecraft sampler on normal and amplified terrain. The 26.4 check also exercises the command tree with and without operator permissions. On 1.12.2 the tests cover the road grid, approaches to villages, bridges and piers. Minecraft 1.16.5 also runs `checkNetwork` because older saves use a different generator. Keep the [route fingerprint](common/src/test/java/dev/fourwinds/roads/route/RouteStabilityCheck.java) stable for a patch release. A changed fingerprint needs an explanation and a check at the edge of existing chunks.

For a bridge, generate X −1088 to −944, Z 2573 to 2717 on seed `38473917` in a vanilla world. Cross it, save, restart and check the approaches again. Generate the same area without Roadworks in `control` and with the mod in `reverse` by loading the eastern chunks first. Close all three worlds before running the [crossing check](tools/check_network_roads.py). The area must contain at least 20 columns marked as road in the save.

```sh
python tools/check_network_roads.py world --control control --other reverse --area -1080 2581 -952 2709
```

For tree clearing, use two fresh NeoForge 1.21.1 saves with the default 0.8 road settings. Generate the same chunks before and after your change, save and quit. Then run `python tools/check_forest.py before after` on the two world folders.

- For the mushrooms and birch, use seed `-2978297211422994489`. Run `/forceload add -496 -336 -369 -145` and `/forceload add -800 -336 -673 -145`.
- For the pines, install TerraFirmaCraft 4.2.16 and use its world preset on seed `38473917`. Run `/forceload add -1920 2336 -1793 2527` and pass `--tfc` to the script.

To run the [Python tool tests](tools/tests), install `nbtlib==2.0.4` and run `python -m unittest discover -s tools -p "test_*.py"`. Use a fresh work folder and installed servers with an accepted EULA. Put the profiles under `path/to/servers` with names such as `server-fabric-1.16.5` or `server-neo-1.21.1`. To check the staged 1.16.5 JARs, run the following command.

```sh
python tools/check_servers.py --servers path/to/servers --new build/distributions/v0.8.1 --work path/to/quick --only 1.16.5 --jdk 8=path/to/jdk8 --quick --jobs 1 --require-treads
```

Use `--require-treads` on a known road. A walk with no saved road treads will fail, even if the world contains plenty of gravel. Omit it when exploring new terrain to get a warning instead.

When both 1.16.5 servers have finished, compare the exact blocks on seed `38473917`. The bounds below are chunk coordinates. `MATCH` means the road floors, paving materials and sign positions agree in these 192 chunks.

```sh
python tools/check_road_changes.py path/to/quick/srv-fabric-1.16.5/world path/to/quick/srv-forge-1.16.5/world --chunks 66 9 81 20
```

The 192 chunks can match even if neither area contains a sign. To check the directions on the wayposts near spawn and the space above the paving, run the [1.16.5 check](tools/check_116_roads.py) on each save. Use `--roadside` on a fresh server walk before anyone opens a barrel. It checks six loot tables and the lantern supports at both ends of the bridge near X 327, Z 161.

```sh
python tools/check_116_roads.py path/to/quick/srv-fabric-1.16.5/world --roadside
python tools/check_116_roads.py path/to/quick/srv-forge-1.16.5/world --roadside
```

For server-only play, start a dedicated Fabric 26.4.1 server with Fabric API and Four Winds. A vanilla client should be refused with the default settings. On a test world, run `/gamerule fourwindsroadworks:generate_four_winds_roads false` and `/fourwinds config set roadTools false`. Restart the server. Join with the same vanilla client and check that the game rule is still false. With generation on, look for the sign at `2232 71 -327` on seed `38473917`.

For the saved-world editor, use a copy of a world with some explored terrain. Quit to **Singleplayer** and choose **Edit → Roads**. Draw a road, exit without saving and compare the save with the original. Repeat and confirm **Save plan**. Only `data/fourwindsroadworks/edits.txt` should change. Reopen the map to check the route, then enter the world and generate fresh chunks along it. The in-game settings must have no editor button.

On Forge 1.21.1 and 26.x, wait a few seconds on the world list after each exit. Also try closing Minecraft while the map is loading. No `saves/.fourwinds-*/preview/serverconfig/` should reappear. Join the real world and check that Forge still loads its server config.

To check the pattern editor before joining a world, start a disposable client with `-Dfourwinds.settings.autotest=titlechange`. This changes the defaults for new worlds in that profile. The last screenshot, `screenshots/settings-template-10-replaced.png`, should show bricks in place of andesite. Close the game and check for `temperate/paved/andesite=bricks` in `config/fourwindsroadworks.properties`. If you reach the title screen and no screenshots appear, check that the loader calls `SettingsKeys.tick()`. On 26.x, use `-Dfourwinds.settings.autotest=shots` with a singleplayer world to check the item icons after joining.

Two extra scenarios require NeoForge 1.21.1 and JDK 21. They exercise that implementation only.

- [Gameplay](tools/qa/gameplay/run.py) starts an installed server with an accepted EULA twice. Pass `--server path/to/server --jar path/to/mod.jar --jdk path/to/jdk21 --work path/to/new-directory`. Keep both logs.
- [Editor](tools/qa/editor/prepare.py) needs a graphical client. Run `python tools/qa/editor/prepare.py path/to/new-profile path/to/mod.jar`. Use the printed agent argument only in that disposable profile. Set both working and game directories to the profile. After the client exits, run `python tools/qa/editor/verify.py path/to/new-profile`. Keep the log and `SHA256.txt`.

For village links, compare the roads from X 332, Z 764 towards X 779, Z 683 on seed `38473917` in Minecraft 1.21.1. The first plan ran diagonally along the bank. Check the actual approaches at both ends, including the junctions. An upgraded 0.8.0 world should keep `villageLinks=false`.

On NeoForge 1.21.1 use seed `38473917` for these crossings. Compare new worlds with and without Roadworks.

- Streams Reflowing 2.17.5. Follow the water under the road near `1280 76 97` with `forceBakedFluid` both on and off.
- Railways Untold 1.2.4.2 and Create 6.0.10. Visit `536 71 175` and wait for the station to finish. Check the track at Y 77 and ride through underneath it. Repeat after reloading the save.

## Checking the README

After each patch, check [README.md](README.md) against the change. Verify the affected gameplay details, supported versions, dependencies, commands and links. Update only the passages that need it.

## Loader versions

The 26.4 JARs also run on Minecraft 26.4.1. We tested Forge 68.0.4, NeoForge 26.4.1.7-beta and Fabric Loader 0.20.1 with Fabric API 0.170.1+26.4.1. Add a version to `testedPatches` in [targets.json](gradle/targets.json) once the same files work on each loader. This lets the server checks and CurseForge use one JAR per loader for both versions.

Each cell gives the build dependency followed by the minimum declared in the mod metadata. A single number means they match. Use the Fabric API release for the Minecraft version in the same row.

| Minecraft | Forge | NeoForge | Fabric Loader | Fabric API |
| --- | --- | --- | --- | --- |
| 26.4 | 67.0.8 | 26.4.0.34-beta | 0.20.1 | 0.169.4 |
| 26.3 | 66.1.9 / 66.0.0 | 26.3.0.118 / 26.3.0.76 | 0.20.1 / 0.19.3 | 0.167.0 / 0.160.6 |
| 26.2 | 65.1.6 / 65.0.0 | 26.2.0.95 / 26.2.0.57 | 0.20.1 / 0.18.4 | 0.161.0 / 0.152.2 |
| 26.1.2 | 64.1.6 / 64.0.0 | 26.1.2.130 / 26.1.2.71 | 0.20.1 / 0.18.4 | 0.155.3 / 0.146.0 |
| 1.21.1 | 52.1.0 | 21.1.267 / 21.1.1 | 0.17.3 / 0.16.0 | 0.116.18 / 0.102.0 |
| 1.20.1 | 47.4.28 / 47.1.0 | — | 0.17.3 / 0.15.6 | 0.92.12 / 0.92.0 |
| 1.19.2 | 43.5.0 / 43.2.0 | — | 0.17.3 / 0.15.0 | 0.77.0 / 0.68.0 |
| 1.18.2 | 40.3.0 / 40.1.0 | — | 0.17.3 / 0.15.0 | 0.77.0 / 0.67.0 |
| 1.16.5 | 36.2.34 | — | 0.17.3 | 0.42.0+1.16 |
| 1.12.2 | 14.23.5.2859 | — | 0.17.3 (Legacy Fabric) | — |

The TerraFirmaCraft test worlds use Forge 1.18.2 with TFC 2.2.33 and Patchouli 71.1, Forge 1.20.1 with TFC 3.2.30 and Patchouli 85, and NeoForge 1.21.1 with TFC 4.2.16 and Patchouli 93.

For 1.12.2, use `server-forge-1.12.2` and `server-legacy-fabric-1.12.2`. Compare spawn chunks on a new save with seed `38473917`. Old servers have no `forceload` command. Forge records each road surface under `fourwindsroadworks:road_ground`. On Legacy Fabric inspect signs and paving instead. There are no rammers on that loader.

When changing [ClassicSurface](loaders/forge/1.12.2/src/main/java/dev/fourwinds/roads/ClassicSurface.java), run separate Forge worlds for Biomes O’ Plenty (`BIOMESOP`), Climatic Biomes (`climatic_bp` and `climatic_real`), WildNature (`WildNature` and `WildNature EX`) and Untouched Nature (`DEFAULT`). Check the actual generator in `level.dat`. Inspect both banks of a wet crossing and the seam at a chunk boundary. Reload the save and compare the same blocks. The [0.7.2 archive](archive/1.12.2/four-winds-roadworks-1.12.2-0.7.2-sources.zip) is only for reproducing older builds.

To check lake edges on Forge 1.12.2, start two new worlds with Climatic Biomes 3.0.1 and `level-type=climatic_bp`. On seed `-1943`, look for cracked stone bricks at `-34 94 134`. On seed `38473917`, the road at `197 63 357` should be coarse dirt. A neighbouring chunk used to cut away the bricks or leave loose gravel over water. Break a road block and reload the world. The gap should stay open.

## Before a release

Use the shared `modVersion` in [gradle.properties](gradle.properties). Bump it once per release. Save-compatible fixes get a patch. Use a minor release for new features, platforms and breaking changes during 0.x. Version 0.8.1 restores the 1.12.2 builds that shipped with 0.7.2. Explain save changes in the [changelog](CHANGELOG.md). After 1.0, breaking changes require a major release.

1. Build every project from a clean checkout, one at a time. Run `python tools/package_release.py`. It checks each JAR and writes the release files and `SHA256SUMS.txt` to `build/distributions/v<version>/`.
2. Repeat the server command for all versions and supported TerraFirmaCraft setups. Remove `--only` and `--quick`, add `--base path/to/previous --rammers --walk` and a `--jdk` for 8, 17, 21 and 25. Use fresh worlds. Investigate each warning in `report.md`, including missing road treads or changed counts. Stop on failure.
3. For a patch on 1.18.2 and later, compare `-Dfourwinds.dumpNetwork` output byte for byte on the same seed. Compare saved blocks with [check_road_changes.py](tools/check_road_changes.py). For client changes, check the oldest and newest supported game on each loader, including signs, held tools and overlays.

### Publishing from GitHub Actions

Pushes to `main` and `*/dev`, pull requests and manual `verify` runs build every target. GitHub runs up to ten builds at once on separate Linux runners. Each uses one Gradle worker. Before uploading, CI checks the Java class versions, JSON files and mixin registrations in each JAR. Download `release-package` from the run for the JARs and checksums. Pushing a tag alone publishes nothing.

In **Settings → Environments**, create `release`. Under **Deployment branches and tags**, select **Selected branches and tags** and add a branch rule for `main` only. Add a [CurseForge upload token](https://authors.curseforge.com/#/settings/api-tokens) as the environment secret `CURSEFORGE_API_TOKEN`. Actions supplies the GitHub token.

1. In **Actions → Build → Run workflow**, choose `main` and `check-curseforge`. Leave the tag blank. This checks the Minecraft, loader, Java, client and server tags. A missing Java tag is skipped. Review the optional projects in [relations](tools/publish_release.py) when adding a loader or Minecraft version. Only an upload can confirm write access to project 1840745.
2. For a new release, change the top heading from `## Unreleased` to `## <modVersion>` in the changelog. Push the matching `v<modVersion>` tag on the tested commit at the tip of `main`. Versions through 0.8.0 are closed.
3. Run **Build** on `main` with `publish` and that tag. The workflow stages the JARs in a GitHub draft and sends them to CurseForge one at a time. It publishes the draft after CurseForge returns a file ID for each JAR. Moderation can take longer. A version ending in `-rc.N` becomes a GitHub prerelease and a CurseForge beta.

If publishing stops, keep the draft and use **Re-run failed jobs** on the same run. For a `PENDING` file, first check the CurseForge project, including files awaiting approval. In the draft, replace `PENDING` with the accepted file ID or with `READY` if you confirmed the upload failed. If unsure, leave it pending. The retry checks the GitHub asset hashes and skips recorded CurseForge IDs.
