# Choose a build

Install the JAR for your Minecraft version and loader on both sides of the game. Roads appear in newly generated Overworld chunks. The Forge and NeoForge builds have separate filenames. On Fabric, install the matching Fabric API from the table. The 1.12.2 Legacy Fabric build includes its own model and language registration.

| Minecraft | Forge | Fabric Loader 0.17.3 | TerraFirmaCraft tested |
| --- | --- | --- | --- |
| 26.3 | 66.1.9 | Fabric API 0.167.0+26.3, on Fabric Loader 0.20.1 | NeoForge 26.3.0.118 builds; TFC has no 26.x release |
| 26.2 | 65.1.6 | Fabric API 0.161.0+26.2, on Fabric Loader 0.20.1 | NeoForge 26.2.0.95 builds; TFC has no 26.x release |
| 26.1.2 | 64.1.6 | Fabric API 0.155.3+26.1.2, on Fabric Loader 0.20.1 | NeoForge 26.1.2.130 builds; TFC has no 26.x release |
| 1.21.1 | 52.1.20 | Fabric API 0.116.18+1.21.1 | NeoForge 21.1.267, TFC 4.2.16 and Patchouli 93. |
| 1.20.1 | 47.4.28 | Fabric API 0.92.12+1.20.1 | Forge, TFC 3.2.30 and Patchouli 85 |
| 1.19.2 | 43.5.0 | Fabric API 0.77.0+1.19.2 | — |
| 1.18.2 | 40.3.0 | Fabric API 0.77.0+1.18.2 | Forge, TFC 2.2.33 and Patchouli 71.1 |
| 1.16.5 | 36.2.34 | Fabric API 0.42.0+1.16 | — |
| 1.12.2 | 14.23.5.2859 | [Legacy Fabric](https://legacyfabric.net/), generation 1 | Forge, TFC Classic 1.7.23.181 |

These are the versions each build is made and tested with. The builds below also start on older ones. The oldest accepted versions are:

| Minecraft | Forge | NeoForge | Fabric Loader | Fabric API |
| --- | --- | --- | --- | --- |
| 26.3 | 66.0.0 | 26.3.0.76 | 0.19.3 | 0.160.6+26.3 |
| 26.2 | 65.0.0 | 26.2.0.57 | 0.18.4 | 0.152.2+26.2 |
| 26.1.2 | 64.0.0 | 26.1.2.71 | 0.18.4 | 0.146.0+26.1.2 |
| 1.21.1 | 52.1.0 | 21.1.1 | 0.16.0 | 0.102.0+1.21.1 |
| 1.20.1 | 47.1.0 | — | 0.15.6 | 0.92.0+1.20.1 |
| 1.19.2 | 43.2.0 | — | 0.15.0 | 0.68.0+1.19.2 |
| 1.18.2 | 40.1.0 | — | 0.15.0 | 0.67.0+1.18.2 |

On Forge 1.12.2, TFC Classic roads use andesite masonry, local gravel and local soil paths. The wooden piers use TFC timber.

The 1.12.2 adapters recognise the default and flat Overworld generators. Forge also recognises the TFC Classic generator.

## Building from source

The root project builds NeoForge 1.21.1. For Forge or Fabric, select the project under `ports/<loader>-<minecraft>`. For example, from the root run `./gradlew -p ports/fabric-1.19.2 build` or `./gradlew -p ports/legacy-fabric-1.12.2 build`. On Windows use `.\gradlew.bat`. The selected project's `build/libs/` directory contains the installable JAR.

Run the root wrapper on JDK 21. Also install JDK 17 for 1.18.2–1.20.1 or JDK 8 for 1.16.5 and Legacy Fabric 1.12.2. If Gradle cannot find a toolchain, pass `-Porg.gradle.java.installations.paths=/path/to/jdk`. Forge 1.12.2 has its own wrapper. Run `./gradlew build` from `ports/forge-1.12.2` with JDK 8.

The 1.18.2–1.21.1 projects take the shared sources from `src/main`, then the layers that fit their version. `src/mc1.19-plus` and `src/mc1.20-plus` hold code for that version and newer, `src/mc1.19-minus` and `src/mc1.20-minus` code for that version and older, and `src/mc<minecraft>` code for one version. 1.16.5 also uses the two `minus` layers. These layers add to each other, so a class may live in only one layer that a project uses; two copies do not compile. The 26.x projects work differently: a later layer replaces a file of the same name.

Minecraft 26.x needs JDK 25 and Gradle 9, so its NeoForge, Forge and Fabric projects build with the wrapper in `ports/gradle9`, for example `ports/gradle9/gradlew -p ports/forge-26.2 build`. They share `ports/modern26.gradle`, which takes the shared sources from `src/main` and then a list of override directories set in each project's `build.gradle`. A file in an override directory replaces the file at the same path in `src/main` and in the directories before it:

- `src/mc26` for every 26.x release;
- the loader's own code: `src/neoforge26`, `ports/forge26-common/src/main` or `ports/fabric26-common/src/main`;
- for 26.1.2 and 26.2, `src/mc26.1-26.2` and the loader's `26.1-26.2` directory, since 26.3 changed how features are registered and how the noise terrain is worked out;
- `src/mc<minecraft>` for one release.

A `dropped.txt` in an override directory lists shared files that those releases leave out.

To try another loader, pass `-PloaderVersion`, and `-PapiVersion` for Fabric API. For example, `./gradlew -p ports/fabric-1.20.1 -PloaderVersion=0.15.6 -PapiVersion=0.92.0 runServer` starts a server on the oldest accepted pair. The 26.x projects take the same properties, run with the Gradle 9 wrapper. Lower a minimum in the mod's descriptor only after a server has started on it and loaded a new world.

## Field checks

The Forge and Fabric servers use vanilla seed `38473917`. On 1.18.2 and later the roads follow the destination network, and the terrain differs between versions, so a road can lie a little elsewhere on each.

| Versions | What to inspect in the saved world |
| --- | --- |
| 1.18.2, 1.19.2, 1.20.1, 1.21.1 | Generate the area round the spawn and run `tools/check_network_roads.py` over the nearest road. Unless a village stands there, a crossroads is close to the spawn on every version. On 1.21.1 use the areas listed in [Contributing](../CONTRIBUTING.md#working-on-generation). The signpost beside the road names the place at its other end and the distance. |
| 26.3 | Generate X −640 to −433, Z −416 to −209 on seed `38473917` with and without the mod, then run `tools/check_network_roads.py` with `--control` over X −624 to −449, Z −400 to −225. NeoForge, Forge and Fabric lay the same road blocks there. The village signpost at X −545, Y 71, Z −324 shows the 3D waypost. |
| 1.16.5 | Load the areas around X/Z 0/0, 176/176, 352/352 and 180/−176. Check the paved surface, headroom and sign blocks in the saved chunks. |
| 1.12.2 | The vanilla crossroads stands at X 181, Z 181. Check the timber crossing at X 107, Y 67, Z 362 and both of its banks. The light on the western-facing pier is at X 931, Y 88, Z −157. In TFC Classic the spawn-area crossroads is at X −179, Y 151, Z 169. |

For TFC on 1.18.2 to 1.21.1, generate a stretch of road between two crossroads and run the same check. The road stone follows the local rock layer.

The 1.12.2 coast check compares all 997 lighthouse block IDs against the structure drawing in the saved chunks. The crossing and village sign models contain 144 and 84 textured faces respectively. Both models were checked in the 1.21.1 and 1.16.5 Forge and Fabric clients and the 1.12.2 Legacy Fabric client.

Install Python's `nbtlib`, then save and close the world before running the matching check from the repository root.

```sh
python tools/check_network_roads.py path/to/world --area X Z END_X END_Z
python tools/check_116_roads.py path/to/1.16.5-world
python tools/check_classic_roads.py path/to/1.12.2-world
python tools/check_classic_roads.py path/to/1.12.2-vanilla-world --coast
```
