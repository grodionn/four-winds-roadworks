# Compatibility

## Minecraft versions and loaders

Find your game version and loader in the [build table](https://github.com/grodionn/four-winds-roadworks/blob/main/ports/README.md). The same row lists the dependencies.

Four Winds 0.7.2 is the final release for Minecraft 1.12.2 on Forge and Legacy Fabric. The road editor isn’t available on either 1.12.2 build.

## Where do roads lead in a modpack?

These are examples from NeoForge 1.21.1 and Forge 1.20.1. A destination needs to exist in the world and be within reach of a road.

| Mod | Places to look for |
| --- | --- |
| Dungeons and Taverns | Villages, taverns and ruins |
| Repurposed Structures | Villages, outposts, temples, pyramids, huts, igloos, mansions and ruins |
| Towns and Towers, ChoiceTheorem’s Overhauled Village | Villages and CTOV outposts |
| YUNG’s Better Desert Temples, Better Jungle Temples and Better Witch Huts | The replacement temples and huts |
| Explorify, When Dungeons Arise | Explorify taverns and ruins, the Greenwood Pub |
| Nature’s Spirit, Ice and Fire | Nature’s Spirit villages and Ice and Fire pixie villages |
| Structory on Forge 1.20.1 | Ruins with remnants of old roads |

Moog’s Voyager Structures, Geophilic, YUNG’s Bridges and Waystones ran alongside the roads in the test pack. Some mods add places without adding road destinations.

## How do I add destinations?

On Minecraft 1.16.5 and later, open **Roads...** and check **Places** before creating the world. Select which structures the network can serve.

On versions with structure tags, put settlements in `fourwindsroadworks:destinations`, other stops in `fourwindsroadworks:landmarks` and ruins in `fourwindsroadworks:ruins`. Use `fourwindsroadworks:sign/` tags to choose the wording on signposts.

## Terrain and other mods

- Terralith, Oh The Biomes We’ve Gone, Biomes O’ Plenty and Regions Unexplored have biome-specific road surfaces. Use `fourwindsroadworks:road_style/` biome tags for other biomes.
- Roads clear Dynamic Trees. The Lost Cities can have roads cutting through cities in the Overworld. Its separate dimension has no Four Winds roads.
- The NeoForge 1.21.1 test pack ran with C2ME, Lithium, Noisium, ModernFix and FerriteCore. Client tests also used Sodium, Iris and Distant Horizons.

## Via Romana

As of Four Winds 0.6.1, Via Romana counts rammer roads for fast travel. On Forge 1.19.2, Via Romana 1.1.3 mostly recognises paved trunk roads.

## TerraFirmaCraft

TFC rammers use lumber, cobblestone, wrought iron or steel. Make paving from TFC soil, stone and bricks. Vanilla villages don’t generate in TFC. Look for roads between crossroads and structures added by other mods.

## How do I enable Roads and Roofs TFC?

Install [Roads and Roofs TFC](https://modrinth.com/mod/ca9X1Phr) and enable `styles` and `roadsAndRoofs`. Look for its blocks in the centre of level roads. Keep the addon installed once those blocks are in your world.

Roads and Roofs 1.0.4 on NeoForge 1.21.1 needs [Block Runner](https://modrinth.com/mod/block-runner) and [Puzzles Lib](https://modrinth.com/mod/puzzles-lib). If the log reports shingle recipe errors, check for ArborFirmaCraft. Adding version 2.1.4 cleared those errors in our test world.

## Tectonic and Terralith

Roads generate on NeoForge 1.21.1 with Tectonic 3.0.28, Terralith 2.6.2 and Lithostitched 1.8.1. Hillside transitions and roadside tree canopies still need a visual check.

## Reporting generation issues

Include a screenshot, coordinates, seed, world preset and mod list in your [GitHub report](https://github.com/grodionn/four-winds-roadworks/issues/new/choose). Specify the Minecraft version and loader.
