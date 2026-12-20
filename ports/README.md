# Choose a build

Install the JAR for your Minecraft version and loader on both sides of the game. Roads appear in newly generated Overworld chunks. The Forge and NeoForge builds have separate filenames. On Fabric, install the matching Fabric API from the table.

Minecraft 1.12.2 support ended with 0.7.2. See the [archived Forge and Legacy Fabric sources](../archive/1.12.2/README.md) for historical builds.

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

## Building from source

The root project builds NeoForge 1.21.1. For Forge or Fabric, select the project under `ports/<loader>-<minecraft>`. For example, from the root run `./gradlew -p ports/fabric-1.19.2 build`. On Windows use `.\gradlew.bat`. The selected project's `build/libs/` directory contains the installable JAR.

Run the root wrapper on JDK 21. Also install JDK 17 for 1.16.5–1.20.1 and JDK 8 for the 1.16.5 Java 8 toolchain. If Gradle cannot find a toolchain, pass `-Porg.gradle.java.installations.paths=/path/to/jdk`.

The 1.18.2–1.21.1 projects take the shared sources from `src/main`, then the layers that fit their version. `src/mc1.19-plus` and `src/mc1.20-plus` hold code for that version and newer, `src/mc1.19-minus` and `src/mc1.20-minus` code for that version and older, and `src/mc<minecraft>` code for one version. These layers add to each other, so a class may live in only one layer that a project uses; two copies do not compile. The 26.x and 1.16.5 projects work differently: a later layer replaces a file of the same name.

Minecraft 26.x needs JDK 25 and Gradle 9, so its NeoForge, Forge and Fabric projects build with the wrapper in `ports/gradle9`, for example `ports/gradle9/gradlew -p ports/forge-26.2 build`. They share `ports/modern26.gradle`, which takes the shared sources from `src/main` and then a list of override directories set in each project's `build.gradle`. A file in an override directory replaces the file at the same path in `src/main` and in the directories before it:

- `src/mc26` for every 26.x release;
- the loader's own code: `src/neoforge26`, `ports/forge26-common/src/main` or `ports/fabric26-common/src/main`;
- for 26.1.2 and 26.2, `src/mc26.1-26.2` and the loader's `26.1-26.2` directory, since 26.3 changed how features are registered and how the noise terrain is worked out;
- `src/mc<minecraft>` for one release.

A `dropped.txt` in an override directory lists shared files that those releases leave out.

### Minecraft 1.16.5

The 1.16.5 projects share `ports/1.16.gradle`. It takes `src/main`, then `src/mc1.20-minus`, `src/mc1.19-minus` and `src/mc1.16.5` as override directories, the same way as on 26.x, with a `dropped.txt` in `src/mc1.16.5`. Data folders are renamed while the resources are copied (`tags/block` to `tags/blocks`, `recipe` to `recipes` and so on), so a 1.16.5 override of a shared data file keeps the shared path.

1.16.5 lacks several things the shared code is written with. Three conventions keep that code the same for every version:

- **Stand-in types.** 1.16.5 has no `TagKey`, `Holder` or SLF4J. `src/mc1.16.5` has classes of those names in the mod's own package. A class in the same package is found before an on-demand import, so a shared file that uses one of these imports its package on demand (`import net.minecraft.tags.*;`), not the class by name. A single-type import of `TagKey`, `Holder`, `Logger` or `LoggerFactory` in `src/main` breaks the 1.16.5 build.
- **`RoadCompat`.** Calls and blocks that 1.16.5 does not have go through `RoadCompat`: the shared one in `src/main` has the modern form, the one in `src/mc1.16.5` the old form or a stand-in block.
- **Lists of biomes and structures.** 1.16.5 has no biome or structure tags. `Tags116` reads the mod's `tags/worldgen` files itself. A biome list with no file is answered from the biome's category, and a structure name of 1.18 is matched to the 1.16.5 structure type.

A 1.16.5 world keeps one of two generators for good. `Generation116` chooses when the Overworld is first opened with this version and writes the choice to `data/fourwindsroadworks_generator.dat`: a world that already exists keeps the four roads of 0.6.1 (`Roads116` with `ports/legacy-common`), a new world gets the network. A mixin calls the generator after the game's own decoration, since 1.16.5 cannot add a feature to every biome from data.

The code is compiled for Java 17, and [JvmDowngrader](https://github.com/unimined/JvmDowngrader) rewrites the built classes for Java 8 before the jar is remapped. The few library classes it adds go under `dev/fourwinds/roads/java8`, and its licence in `ports/java8` goes into the jar. `tools/package_release.py` refuses a 1.16.5 jar that holds a class newer than Java 8. To run the rewritten classes on a real Java 8, install JDK 8 and use `./gradlew -p ports/fabric-1.16.5 runServerJava8`. Forge 1.16.5 does not start on the JDK that builds it, so `runServerJava8` is also how to run its development server.

To try another loader, pass `-PloaderVersion`, and `-PapiVersion` for Fabric API. For example, `./gradlew -p ports/fabric-1.20.1 -PloaderVersion=0.15.6 -PapiVersion=0.92.0 runServer` starts a server on the oldest accepted pair. The 26.x projects take the same properties, run with the Gradle 9 wrapper. Lower a minimum in the mod's descriptor only after a server has started on it and loaded a new world.

## Field checks

The Forge and Fabric servers use vanilla seed `38473917`. On 1.16.5 and later the roads follow the destination network, and the terrain differs between versions, so a road can lie a little elsewhere on each.

| Versions | What to inspect in the saved world |
| --- | --- |
| 1.18.2, 1.19.2, 1.20.1, 1.21.1 | Generate the area round the spawn and run `tools/check_network_roads.py` over the nearest road. Unless a village stands there, a crossroads is close to the spawn on every version. On 1.21.1 use the areas listed in [Contributing](../CONTRIBUTING.md#working-on-generation). The signpost beside the road names the place at its other end and the distance. |
| 26.3 | Generate X −640 to −433, Z −416 to −209 on seed `38473917` with and without the mod, then run `tools/check_network_roads.py` with `--control` over X −624 to −449, Z −400 to −225. NeoForge, Forge and Fabric lay the same road blocks there. The village signpost at X −545, Y 71, Z −324 shows the 3D waypost. |
| 1.16.5 | A new world: generate the area round the spawn; a crossroads is close to it, at X 180, Z 208. A world made with 0.6.1: load the areas around X/Z 0/0, 176/176, 352/352 and 180/−176, then run `tools/check_116_roads.py` to check the paved surface, headroom and sign blocks in the saved chunks. |

For TFC on 1.18.2 to 1.21.1, generate a stretch of road between two crossroads and run the same check. The road stone follows the local rock layer.

The crossing and village sign models contain 144 and 84 textured faces respectively. Both models were checked in the 1.21.1 and 1.16.5 Forge and Fabric clients.

Install Python's `nbtlib`, then save and close the world before running the matching check from the repository root.

```sh
python tools/check_network_roads.py path/to/world --area X Z END_X END_Z
python tools/check_116_roads.py path/to/1.16.5-world
```
