# ![Grodion’s Four Winds Roadworks](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/cover.png)

[CurseForge](https://www.curseforge.com/minecraft/mc-mods/grodions-four-winds-roadworks) · [Releases](https://github.com/grodionn/four-winds-roadworks/releases) · [Report a bug](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [For developers](#for-developers)

Four Winds Roadworks connects villages and landmarks in Minecraft Java Edition with roads and bridges. Plan a route in the Road Editor or pave it as you walk in Survival.

[![Watch the Four Winds Roadworks 0.8.0 trailer on YouTube](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/trailer.jpg)](https://youtu.be/Y4q4OFF4Xqo)

## Roads between villages

![A rider crosses a stone bridge, a hanging bridge and a covered bridge.](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/bridges.gif)

Look for signs at forks and along long village roads. They give the direction and approximate distance by road. You’ll see the same village name in the road editor and at its gates. A village sign also shows the biome at the far end when it’s known. By default, you move **15% faster** on generated roads, on foot or on horseback.

In new worlds on 1.16.5 and later, a village that can’t reach another village through nearby crossroads tries a direct road. A steep ridge or a long stretch of ocean can still leave it cut off. Turn off **Village connections** before creating the world to keep the previous rules.

Wandering traders and village cartographers sell road maps. You can see where a road leads even if you’ve never been there.

Look in the barrels by the road for food, torches and other supplies. This applies to new stops on 1.16.5 and later.

## Building roads in Survival

![Four rammers lay dirt, gravel, cobblestone and stone bricks as the player walks.](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/four-rammers.gif)

There are four rammers, from wood to diamond. Each lays a different surface and has six modes. Smooth out a bend, level a courtyard or pick two points. Sparks trace the route before you spend any paving material.

Craft a signpost from a sign and a stick. Name it “Home”, link it to your doorstep and place it at the fork. The arrow will point the way home.

If you bump your head on the plaque, it swings.

![The plaque on the Home signpost swings as the player walks into it.](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/home.gif)

## The Road Editor

Before you create a world, drag a road around the plot you’ve picked for your house and move spawn to the front gate. You can also choose which structures get roads and which blocks to pave them with.

**In 0.8.1**, save and quit before editing an existing world. On 1.16.5 and later, in **Singleplayer**, select the world and choose **Edit → Roads**. The map uses the seed and world settings, so you won’t see your buildings. **Save plan** affects only chunks you generate later. A road can stop at the edge of explored terrain. On 1.16.5, worlds with the original four roads have no editable plan.

For a full backup, choose **Make Backup** on the Edit screen before opening **Roads**. If Minecraft offers a backup while the map loads, that copy contains only the preview.

Here’s the same stretch of river with four different crossing settings.

![Four options, from open water to a raised bridge.](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/four-crossings.gif)

## Mod compatibility

![An acacia bridge in Terralith, a road in Oh The Biomes We’ve Gone and a lily pond in Biomes O’ Plenty.](https://raw.githubusercontent.com/grodionn/four-winds-roadworks/48dd73358310c1013f306e8f04770fc2516461b6/docs/curseforge/0.8.0/worlds.gif)

Roads use local materials in biomes from Terralith, Biomes O’ Plenty and Oh The Biomes We’ve Gone. For TerraFirmaCraft, check [which versions of TFC and Patchouli we tested](CONTRIBUTING.md#loader-versions).

## Installation and multiplayer

**Which file do I need?** [Download the JAR](https://www.curseforge.com/minecraft/mc-mods/grodions-four-winds-roadworks/files/all) for your Minecraft version and loader. Put it in `mods/` and remove older copies. Fabric on 1.16.5 and later also needs Fabric API. Forge and NeoForge have separate files. Minecraft 26.4 and 26.4.1 use the same mod files. Install the loader and, on Fabric, the API for your exact Minecraft version.

**What about 1.12.2?** Use the Forge or Legacy Fabric build. Both keep the old road grid, bridges and turnoffs to villages. New turnoff signs give each village a name. Forge also has rammers. Legacy Fabric needs Fabric Loader but no Fabric API. The editor, trader maps, speed bonus and signpost recipes need 1.16.5 or later. Worlds from 0.7.2 keep the roads you’ve already explored.

**Do I need a new world?** Rammers work straight away. Roads between villages appear in newly generated Overworld chunks. To build the whole network yourself, choose “No roads” at world creation.

**Can I use the editor on a server?** The map opens in singleplayer. To use your plan on a new server, press **Ctrl+S** on the editor map. Copy the `.roadplan` file from `config/fourwindsroadworks/plans/` to the same folder on the server. Set `level-seed` in `server.properties` to the seed in the plan before creating the world. By default, install the same build on the server and each client.

**Can friends join without the mod?** Yes, on a dedicated server running 1.16.5 or later. For a new world, set `roadTools=false` in `config/fourwindsroadworks.properties` before the first start. Roads still generate. Other mods on the server may still require a client install.

**Already have a world?** Back it up first. Run `/fourwinds config set roadTools false` and restart the server. As chunks and inventories load, rammer paving and tools turn into vanilla blocks and items. Turning the tools back on won’t undo that. To pause paving temporarily, use `/fourwinds rammers off`.

[Changelog](CHANGELOG.md)

*Filmed in Minecraft. I used AI tools while developing the mod.*

## For developers

Use JDK 21 to run `./gradlew -q roadTargets` from the repository root. Pick a build and open its folder as a Gradle project in your IDE.

| Minecraft and loader | JDK | Build and run the road checks |
| --- | --- | --- |
| Forge 1.12.2 | 8 | `./gradle/4/gradlew -p loaders/forge/1.12.2 build` |
| Fabric 1.21.1 | 21 | `./gradlew -p loaders/fabric/1.21.1 build` |
| Forge 26.4 | 25 | `./gradle/9/gradlew -p loaders/forge/26.4 build` |

On Windows run the matching `gradlew.bat` from the root, `gradle/4` or `gradle/9`. The JAR goes into the selected project’s `build/libs/` directory.

[common](common/src/main) holds shared code. The 1.12.2 builds share road geometry and village names with later versions. Look in [minecraft](minecraft) for game version differences and [loaders](loaders) for loader integration. To find which builds use a class, run `./gradlew -q roadSources -ProadFile=RammerItem`.

[Source layout and tests](CONTRIBUTING.md) · [Loader versions](CONTRIBUTING.md#loader-versions) · [Builds](https://github.com/grodionn/four-winds-roadworks/actions/workflows/build.yml) · [MIT license](LICENSE)
