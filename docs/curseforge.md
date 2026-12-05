**Developed with AI assistance. Screenshots are in-game captures, colour-graded; the title card was drawn by script.**

[![The Four Winds Roadworks title over a trader and two llamas crossing a stone bridge at sunset](https://github.com/grodionn/four-winds-roadworks/raw/main/art/four-winds-header.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

Four Winds Roadworks generates a road network across the Overworld. Roads run between villages, crossroads and landmarks, so each one ends somewhere you can actually go.

On 1.18.2 and newer you get:

- Trunk roads, 5 blocks wide, between crossroads a few hundred blocks apart. There is usually a crossroads or a village near spawn.
- Lanes, 4 blocks wide, between neighbouring villages. A lane that reaches a trunk road joins it at a junction.
- Tracks, 3 blocks of trodden earth, out to outposts, temples, witch huts, igloos and mansions.
- A signpost where a road leaves a crossroads or a village, with the place at the other end and the distance to it.
- Timber bridges over small streams and stone arches over rivers and lakes.
- Fences, dry-stone walls, hedges and milestones along the way, and now and then a roofed bench or a mounting stone.

Each road takes its look from the country it crosses: packed snow with marker poles, sand tracks in the desert, log roads through wetland, mossy jungle trails, and old imperial highways with ditches and milestones. Long roads have inns with a stable, crossroads have wells and notice boards, rivers get covered bridges, trestles and fords, and a village up a steep slope gets a road winding up to it in hairpin bends. Walking or riding on a road is 15% faster. Each of these can be switched off in `config/fourwindsroadworks.properties`.

Roads go round lakes and steep slopes and cross a ridge at its lowest point. A tree in the way is cut down whole. Roads only generate in the Overworld, and they work with Terralith, Tectonic, Biomes O' Plenty, Oh The Biomes We've Gone and Regions Unexplored.

1.16.5 and 1.12.2 still use the older generator: main roads with short turnings to villages, tunnels through mountains, and wooden piers on sheltered coasts, some with a lighthouse. [Screenshots](https://github.com/grodionn/four-winds-roadworks/blob/main/docs/gallery/README.md)

### Installation

Pick the file for your Minecraft version and loader and put it on both the client and the server. Roads only appear in chunks generated after you install it.

- **26.3, 26.2, 26.1.2**: NeoForge, Forge, Fabric
- **1.21.1**: NeoForge, Forge, Fabric
- **1.20.1, 1.19.2, 1.18.2, 1.16.5**: Forge, Fabric
- **1.12.2**: Forge, Legacy Fabric (generation 1)

Fabric 1.16.5 and newer needs Fabric API. TerraFirmaCraft is optional: with it installed, roads and piers are built from TFC materials on Forge 1.12.2, 1.18.2 and 1.20.1 and on NeoForge 1.21.1. [Tested loader and dependency versions](https://github.com/grodionn/four-winds-roadworks/blob/main/ports/README.md)

### Bugs and help

If a road does something odd, open an issue with the seed, the coordinates and a screenshot from the road. Translations, testing and pull requests are welcome, see the contributor guide. You can put the mod in modpacks; the code is MIT.

[Report a problem](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [Contribute](https://github.com/grodionn/four-winds-roadworks/blob/main/CONTRIBUTING.md) · [MIT licence](https://github.com/grodionn/four-winds-roadworks/blob/main/LICENSE)
