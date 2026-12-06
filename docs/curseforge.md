**Developed with AI assistance. Screenshots are in-game captures, colour-graded; the title card was drawn by script.**

[![The Four Winds Roadworks title over a trader and two llamas crossing a stone bridge at sunset](https://github.com/grodionn/four-winds-roadworks/raw/main/art/four-winds-header.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

Four Winds Roadworks adds roads to world generation. As you explore, the Overworld gets roads between villages, roads out to temples, outposts and other structures, and trunk roads across open country between crossroads. A road always leads to a place, and the signposts on it tell you which place and how far it is.

### Roads (1.18.2 and newer)

- Trunk roads, 5 blocks wide, between crossroads and distant villages. Open country has a crossroads every few hundred blocks, and there is usually one near spawn.
- Lanes, 4 blocks wide, between neighbouring villages. A lane that reaches a trunk road joins it.
- Tracks, 3 blocks wide, to pillager outposts, temples, witch huts, igloos and mansions.
- Narrow mountain roads with hairpin bends up to villages and landmarks on steep slopes.
- Old, half-overgrown roads from some ruins to the nearest road.

### Signposts and bridges

- A roofed wooden signpost where a road leaves a crossroads or a village. Its boards show the place at the other end of the road and the distance to it, and they swing when you bump them with your head.
- Timber bridges over streams and stone arch bridges over rivers.
- Covered bridges in snowy country and deep forest, timber trestles over deep gullies, and fords with stepping stones across shallow streams. A long bridge on a main road has a keeper's hut.

### The road surface depends on the biome

Snowy roads are packed snow marked by poles. Desert roads are sand tracks with sandstone ruts, savanna roads are two deep ruts with grass between them, and in deep forest the road is podzol and moss. Wetland roads are logs laid side by side. In the jungle a mossy trail turns into broken temple paving near a jungle temple. Some trunk roads are old imperial highways with stone paving, ditches and milestones that show the distance to the next crossroads. Busy roads stay paved, and little-used tracks are overgrown.

### Along the road

- Fences, dry-stone walls and hedges from the local wood and stone, milestones, benches and mounting stones.
- A gate, trees and lamps where a road enters a village.
- An inn with a stable halfway along a long road, or a caravan camp in the desert.
- Wells at some crossroads, notice boards where several roads meet, wayside shrines, a cairn at the top of a pass and a warning sign before a pillager outpost.

### Speed, advancements and settings

Walking or riding on a road is 15% faster, and three advancements count the distance you travel on roads. Road styles, inns, wells, signs, the speed bonus and the other extras can each be turned off in `config/fourwindsroadworks.properties`.

### How the roads are laid

Roads go round lakes and steep slopes, cross a ridge at its lowest point and cross a river where it is narrow. A crossroads that only one road reached gets a road on to the nearest village or road. There are no tunnels: a road climbs the hill or runs through an open cutting, and crosses a hollow on an earth bank. A tree in the way is cut down whole, and lava next to the road turns into obsidian and cobblestone. A seed gives the same roads whatever order the chunks are explored in.

### 1.16.5 and 1.12.2

These versions use the older generator. Four main roads meet near the centre of the world, villages get short turnings, a mountain road can go through a tunnel, and some coastal roads end at a pier with a lighthouse. There are no road styles, fences, walls or roadside places. [Screenshots](https://github.com/grodionn/four-winds-roadworks/blob/main/docs/gallery/README.md)

### Compatibility

Roads are built only in the Overworld, in every biome, including biomes from other mods. On NeoForge 1.21.1 they have been checked with Terralith, Tectonic, Biomes O' Plenty, Oh The Biomes We've Gone and Regions Unexplored. TerraFirmaCraft is optional: with it installed, roads and piers are built from TFC materials on Forge 1.12.2, 1.18.2 and 1.20.1 and on NeoForge 1.21.1. A modpack can add its own structures as road destinations and give modded biomes a road style with tags; the [README](https://github.com/grodionn/four-winds-roadworks#playing) lists them.

### Installation

Put the file for your Minecraft version and loader on both the client and the server. Roads appear only in chunks generated after you install the mod, so in an existing world you find them in land you have not explored yet.

- **26.3, 26.2, 26.1.2**: NeoForge, Forge, Fabric
- **1.21.1**: NeoForge, Forge, Fabric
- **1.20.1, 1.19.2, 1.18.2, 1.16.5**: Forge, Fabric
- **1.12.2**: Forge, Legacy Fabric (generation 1)

Fabric 1.16.5 and newer needs Fabric API. [Tested loader and dependency versions](https://github.com/grodionn/four-winds-roadworks/blob/main/ports/README.md)

### Bugs and help

If a road looks wrong, open an issue with the seed, the coordinates and a screenshot. You can use the mod in modpacks. The code is under the MIT licence.

[Report a problem](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [Contribute](https://github.com/grodionn/four-winds-roadworks/blob/main/CONTRIBUTING.md) · [MIT licence](https://github.com/grodionn/four-winds-roadworks/blob/main/LICENSE)
