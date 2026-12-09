Four Winds Roadworks puts roads into the Minecraft Overworld. Leave a village by its gate and the lane takes you to the next village. Wider trunk roads cross open country from one crossroads to the next, and tracks turn off to temples, outposts, taverns and the structures of other mods. Every road goes somewhere, and the signpost where it starts names the place and tells you how far it is.

If the world left your base off the map, craft a rammer and lay a road to it yourself as you walk.

### At a glance

- Roads between villages, structures and crossroads, with signposts, bridges, inns, wells and milestones.
- Rammers: hand tools that lay the same roads under your feet as you walk, from a dirt track to a stone-brick highway. New in 0.6.0: on every version and loader except Legacy Fabric 1.12.2. See **Rammers**.
- Each road takes its look from the biome it crosses: snow, desert, savanna, forest, wetland and jungle roads.
- Works with structure mods and biome mods: roads lead to their villages, taverns and temples, and their biomes get road styles. See **Mod compatibility**.
- Minecraft 1.12.2 to 26.3 on NeoForge, Forge and Fabric. Install it on the client and the server.
- Roads appear in newly generated chunks, so you can add it to an existing world.
- Every part can be switched off in a settings file.

### Screenshots

[![An inn with a smoking chimney beside a road across the savanna](https://media.forgecdn.net/attachments/2351/0/roadside-inn-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*An inn beside a road across the savanna.*

[![A crossroads of two old imperial highways in the forest, with a roofed well, a stone trough and a notice board](https://media.forgecdn.net/attachments/2351/1/crossroads-well-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A crossroads of two old imperial highways, with a well, a trough and a notice board.*

[![A lane enters a village under a timber gate, past a roofed signpost and a lamp](https://media.forgecdn.net/attachments/2351/2/village-gate-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A lane enters a village under a timber gate.*

[![An old imperial highway climbs to a cairn at the top of a savanna pass](https://media.forgecdn.net/attachments/2351/3/mountain-pass-cairn-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*An imperial highway climbs to a cairn at the top of a pass.*

[![A rutted track across the savanna, with a sign warning of the pillager outpost it leads to](https://media.forgecdn.net/attachments/2351/4/savanna-track-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A rutted savanna track, with a sign warning of the pillager outpost ahead.*

[![A road through a dark oak forest](https://media.forgecdn.net/attachments/2351/5/dark-forest-road-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A road through a dark oak forest.*

[![Trunk roads, lanes and tracks joining villages, landmarks and crossroads, drawn over a map of 3 km of land](https://media.forgecdn.net/attachments/2351/6/road-network-map-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*The road network of 3 km round spawn, drawn from a saved world. [More screenshots and maps](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)*

### Roads between villages and structures (1.18.2 and newer)

- Trunk roads, 5 blocks wide, between crossroads and distant villages. Open country has a crossroads every few hundred blocks, and there is usually one near spawn.
- Lanes, 4 blocks wide, between neighbouring villages. A lane that reaches a trunk road joins it.
- Tracks, 3 blocks wide, to pillager outposts, temples, witch huts, igloos and mansions, and to the taverns and other landmarks of structure mods.
- Narrow mountain roads with hairpin bends up to villages and landmarks on steep slopes.
- Old, half-overgrown roads from some ruins to the nearest road.

### Signposts and bridges

- A roofed wooden signpost where a road leaves a crossroads or a village. Its boards show the place at the other end of the road and the distance to it, and they swing when you bump them with your head.
- Timber bridges over streams and stone arch bridges over rivers.
- Covered bridges in snowy country and deep forest, timber trestles over deep gullies, and fords with stepping stones across shallow streams. A long bridge on a main road has a keeper's hut.

### Road styles by biome

Snowy roads are packed snow marked by poles. Desert roads are sand tracks with sandstone ruts, savanna roads are two deep ruts with grass between them, and in deep forest the road is podzol and moss. Wetland roads are logs laid side by side. In the jungle a mossy trail turns into broken temple paving near a jungle temple. Some trunk roads are old imperial highways with stone paving, ditches and milestones that show the distance to the next crossroads. Busy roads stay paved, and little-used tracks are overgrown.

### Inns, wells and other roadside places

- Fences, dry-stone walls and hedges from the local wood and stone, milestones, benches and mounting stones.
- A gate, trees and lamps where a road enters a village.
- An inn with a stable halfway along a long road, or a caravan camp in the desert.
- Wells at some crossroads, notice boards where several roads meet, wayside shrines, a cairn at the top of a pass and a warning sign before a pillager outpost.

### Speed bonus, advancements and config

Walking or riding on a road is 15% faster, and three advancements count the distance you travel on roads. Road styles, inns, wells, signs, the roads to the places of other mods, the speed bonus and the other extras can each be turned off in `config/fourwindsroadworks.properties`, and `roads=false` turns off the generated roads altogether.

### How road generation works

Roads go round lakes and steep slopes, cross a ridge at its lowest point and cross a river where it is narrow. A crossroads that only one road reached gets a road on to the nearest village or road. There are no tunnels: a road climbs the hill or runs through an open cutting, and crosses a hollow on an earth bank. A tree in the way is cut down whole, and lava next to the road turns into obsidian and cobblestone. A seed gives the same roads whatever order the chunks are explored in.

### Rammers: tools for laying a road yourself

[![A player walks across a meadow with an iron rammer, and a cobbled road appears under their feet](https://github.com/grodionn/four-winds-roadworks/raw/main/docs/gallery/rammer-laying.gif)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*The iron rammer lays a cobbled road as you walk.*

A rammer is a hand tool for building roads. Use it once to start and again to stop: while it glints, the road is laid under you and a block and a half ahead as you walk, run or jump. Pave the way from your base to the nearest village, join two villages the world left apart, or lay a highway through your town at walking pace. The roads look like the ones the mod generates, built from the same vanilla blocks, with a kerb or verge along the edges and worn, mossy and mended patches.

[![Four roads laid with the wooden, stone, iron and diamond rammers run side by side down to a bay](https://media.forgecdn.net/attachments/2357/71/rammer-roads-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A track, a lane, a road and a highway, one from each rammer.*

- **Wooden rammer**: a track of trodden earth, 3 blocks wide.
- **Stone rammer**: a gravel lane, 4 blocks wide.
- **Iron rammer**: a cobbled road, 5 blocks wide.
- **Diamond rammer**: a stone-brick highway, 5 blocks wide.

Rammers are crafted from three logs, stone, iron ingots or diamonds around two sticks. A higher grade takes over a lower one it crosses, so a track can become a road later.

[![A track, a lane and a road step down grassy terraces, each following the ground](https://media.forgecdn.net/attachments/2357/70/rammer-slope-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*Each road follows the ground down the terraces.*

The road follows the ground as it lies: a rammer turns the top blocks of earth, sand, gravel, clay and mud into road and never digs or builds up, so a road climbs a hill and steps down terraces the way the land does. The iron and diamond rammers also pave over natural rock. Paths, farmland, cobblestone and the roads the mod generated are left alone. Breaking a road block gives back the ground it was made from.

[![The mod's creative tab with the four rammers, the paving and the paving pack, and the iron rammer's tooltip](https://media.forgecdn.net/attachments/2357/73/rammer-tab-png.png)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*The rammers, the paving and the paving pack have a creative tab of their own.*

Each block of road uses one piece of paving from your inventory: **roadbed** (dirt, sand and gravel, four at a time) for the wooden and stone rammers, **setts** (cobblestone and roadbed) for the iron one and **paving bricks** (stone bricks and setts) for the diamond one. A **paving pack**, sewn from six leather and two string, holds nine stacks of paving, and the rammer takes from it when you have no loose paving. Fill and empty it with right-click, as with a bundle. Rammers wear by one for each block of road, mend on an anvil with what they were made of, and take Unbreaking and Mending. With TerraFirmaCraft they are made from TFC lumber, cobblestone, wrought iron and steel, and the paving from TFC soil, stone and bricks.

[![A stone-brick highway laid with the diamond rammer runs down to a bay](https://media.forgecdn.net/attachments/2357/72/rammer-highway-jpg.jpg)](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

*A stone-brick highway from the diamond rammer.*

On a server a rammer works only where the player could break and place blocks by hand, so claims, colonies and spawn protection stop it (claims checked with Open Parties and Claims and Flan), and block-logging mods record every block. Operators can switch all rammers off with `/fourwinds rammers off`, and a log file records who laid which stretch. Settings change how much paving a rammer uses and how much of each server tick it may take. For a server that only wants the rammers, the generated roads can be switched off.

### Mod compatibility

Roads are built only in the Overworld, in every biome, including biomes from other mods. The mods below were tested with a server that generated the land and recorded every planned road.

**Structure mods: roads lead to their places** (NeoForge 1.21.1 and Forge 1.20.1)

- **Dungeons and Taverns**: lanes to its villages, tracks to its taverns, forgotten roads from its ruins.
- **Repurposed Structures**: lanes to its villages; tracks to its outposts, pyramids, temples, witch huts, igloos and mansions; forgotten roads from its ruins.
- **YUNG's Better Desert Temples, Better Jungle Temples and Better Witch Huts**: tracks lead to the new temples and huts, and never to the vanilla ones they replace.
- **Towns and Towers** and **ChoiceTheorem's Overhauled Village**: lanes to their villages, tracks to CTOV's outposts.
- **Explorify**: tracks to its taverns, forgotten roads from its ruins.
- **When Dungeons Arise**: a track to the Greenwood Pub.
- **Structory**: forgotten roads from its ruins (Forge 1.20.1).
- **Nature's Spirit**: lanes to its villages.
- **Moog's Voyager Structures**, **Geophilic**, **YUNG's Bridges** and **Waystones** were in the same test pack and generate alongside the roads.

A signpost names a tavern, a temple or an outpost for what it is. A village under the sea or a structure deep underground gets no road.

**Terrain and biome mods: roads take the local style** (NeoForge 1.21.1)

- **Terralith**, **Oh The Biomes We've Gone**, **Biomes O' Plenty** and **Regions Unexplored**: their snowy, desert, savanna, forest, wetland and jungle biomes get the matching road style.
- **Tectonic**, alone and with Terralith: roads follow its terrain.
- **TerraFirmaCraft**: roads and piers are built from TFC soil, stone and timber on Forge 1.12.2 (Classic), 1.18.2 and 1.20.1 and on NeoForge 1.21.1.

**Performance mods** (NeoForge 1.21.1): with **C2ME**, **Lithium**, **Noisium**, **ModernFix** and **FerriteCore** the roads come out block for block the same as without them. **Sodium**, **Iris** and **Distant Horizons** were used on the client for the screenshots.

**Other mods**: with **Ice and Fire** installed, tracks lead to its pixie villages, which gives a TerraFirmaCraft world, where there are no villages, somewhere to go. The trees of **Dynamic Trees** are cleared from the road like any other tree. **The Lost Cities** builds its cities in a dimension of its own, where there are no roads; if you set it to build them in the Overworld, the roads run straight through them.

**Via Romana** (1.21.1 and 1.20.1): the generated roads and the roads laid with a rammer count as paths for its fast travel between signs. Only the bare stretches of a desert sand track or an overgrown jungle trail need a few slabs or dirt paths before it will chart them. On Forge 1.19.2 there is only the older Via Romana 1.1.3, which counts mostly the paved trunk roads.

**For modpacks**: add structures to the `fourwindsroadworks:destinations`, `landmarks` and `ruins` structure tags, choose what a signpost calls a landmark with the `fourwindsroadworks:sign/` tags, and give a modded biome a road style with the `fourwindsroadworks:road_style/` biome tags. Any village in the `#minecraft:village` tag is joined automatically. The [README](https://github.com/grodionn/four-winds-roadworks#playing) lists the tags.

### FAQ

**How is it different from other road mods?** The roads are planned from the seed as part of the terrain, so the same seed always gives the same roads. On 1.18.2 and newer they stay on the surface: a road goes over the hill or through an open cutting, and there are no tunnels. Signposts name the place ahead and the distance to it, and there are inns, wells and wayside shrines along the way. It runs on Minecraft 1.12.2 to 26.3 on NeoForge, Forge and Fabric, and builds from local soil and stone in a TerraFirmaCraft world.

**Does it work in an existing world?** Yes. Roads are built in chunks generated after you install the mod, so you find them in land you have not explored yet. Where old and new land meet, a road can start or stop at the edge.

**Does it go on the server, the client or both?** Both, with the same file. Dedicated servers work.

**Does it work in the Nether or the End?** No, roads are built only in the Overworld. A superflat, debug or empty sky-block world gets no roads.

**Will an update move my roads?** Patch releases never move roads: every build checks that the route planner still lays the same lines. A new feature can change the look of new chunks, and you can switch any part off in the settings file.

**Is it heavy?** Roads are planned on background threads from the ground the world generator would make, so no chunk waits for its neighbours. In the 0.2.0 benchmark, walking 1,280 blocks into a new Terralith and Tectonic world took 137 seconds with the mod and 126 seconds without it.

**My structure mod is not listed. Will roads reach it?** Villages in the `#minecraft:village` tag get a lane anyway. For other structures a modpack can add them to the tags above, or open an issue and ask for the mod to be added.

**Can I use only the rammers, without the generated roads?** Yes. Set `roads=false` in `config/fourwindsroadworks.properties`, or turn off the `generateFourWindsRoads` game rule when you create a single-player world (on Minecraft 26.x the rule is `fourwindsroadworks:generate_four_winds_roads`; on 1.12.2, set it with `/gamerule`).

**Can I use it in my modpack?** Yes. The code is under the MIT licence.

### 1.16.5 and 1.12.2

These versions use the older generator. Four main roads meet near the centre of the world, villages get short turnings, a mountain road can go through a tunnel, and some coastal roads end at a pier with a lighthouse. There are no road styles, fences, walls or roadside places. [Screenshots](https://github.com/grodionn/four-winds-roadworks/tree/main/docs/gallery)

### Installation

Put the file for your Minecraft version and loader on both the client and the server. Roads appear only in chunks generated after you install the mod, so in an existing world you find them in land you have not explored yet.

- **26.3, 26.2, 26.1.2**: NeoForge, Forge, Fabric
- **1.21.1**: NeoForge, Forge, Fabric
- **1.20.1, 1.19.2, 1.18.2, 1.16.5**: Forge, Fabric
- **1.12.2**: Forge, Legacy Fabric (generation 1)

Fabric 1.16.5 and newer needs Fabric API. [Tested loader and dependency versions](https://github.com/grodionn/four-winds-roadworks/blob/main/ports/README.md)

### Bugs, help and Discord

If a road looks wrong, open an issue with the seed, the coordinates and a screenshot. For questions, or to show a road you found, come to the [Discord server](https://discord.gg/5bNDnt4768). You can use the mod in modpacks. The code is under the MIT licence.

The mod is written with the help of AI tools. Every screenshot on this page was taken in the game.

[Report a problem](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [Contribute](https://github.com/grodionn/four-winds-roadworks/blob/main/CONTRIBUTING.md) · [MIT licence](https://github.com/grodionn/four-winds-roadworks/blob/main/LICENSE)
