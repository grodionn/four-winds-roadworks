<h1><img src="src/main/resources/four-winds.png" width="64" height="64" align="absmiddle" alt=""> Grodion's Four Winds Roadworks</h1>

**Developed with AI assistance. Screenshots are in-game captures, colour-graded; the title card was drawn by script.**

[Installation](#playing) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/grodions-four-winds-roadworks) · [Gallery](docs/gallery/README.md) · [Report an issue](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [Contributing](CONTRIBUTING.md) · [Russian edition](README.ru.md)

Four Winds Roadworks lays roads across the Overworld that go from one place to another: between villages, crossroads and landmarks. Open country gets a signposted crossroads every few hundred blocks, and trunk roads link them up. If there is no village at spawn and the ground there is dry and level, you get a crossroads near spawn.

[![The Four Winds Roadworks title over a trader and two llamas crossing a stone bridge at sunset](art/four-winds-header.jpg)](docs/gallery/README.md)

What gets built on 1.18.2 and newer:

- Trunk roads, 5 blocks wide, between crossroads and distant villages.
- Lanes, 4 blocks wide, between neighbouring villages. A lane that reaches a trunk road joins it at a junction.
- Tracks, 3 blocks wide, out to outposts, temples and witch huts, and to the taverns and other landmarks of structure mods.
- A roofed wooden signpost where a road leaves a crossroads or a village, with the place at the other end and the distance to it. On 1.16.5 and later, its hanging plaque swings when you bump it with your head.
- Timber decks over short crossings, with a low earth bank back down to the road. Wider rivers get a row of stone arches on dressed stone piers, mossy at the waterline, with a dressed stone course across the deck over each pier.
- In snowy country and deep forest a short bridge can have walls and a roof. A lesser road crosses a deep gully on a timber trestle and fords a shallow stream over a cobbled bed with stepping stones. A long bridge on a main road has a keeper's hut at one end.
- Post-and-rail fences, dry-stone walls and hedges (no hedges in TerraFirmaCraft), a milestone by a main road now and then, a timber gate where a lane enters a village, and the odd roofed bench or mounting stone.

Some straight bits of lane have broken cart ruts with grass between them, and the rest is patchy trodden earth with stones and grass showing through. Next to a stone bridge the road is cobbled between dressed kerbs and fades to gravel, then earth, over the next few dozen blocks. A crossroads gets its own patch of gravel or paving, sometimes with a shelter or mounting steps.

Each road takes its look from the land it crosses and from how much it is used. Main roads stay paved for longer and wear more slowly; little-used tracks are overgrown. In snow the road is packed snow marked by poles, in the desert a sand track with sandstone ruts, on the savanna two deep ruts with grass between them, in deep forest a soft ride of podzol and moss, in wetland a road of logs laid side by side, and in the jungle a mossy trail that turns into broken temple paving near a jungle temple. Some trunk roads are old imperial highways, with dressed stone paving, dry ditches, walls set back from the road and milestones that give the distance to the next crossroads. Fences and walls use the local wood and stone, and the road into a village gets trees, lamps and a board by the gate.

On the way you can find an inn with a stable halfway along a long road (a caravan camp in the desert), a well and trough at some crossroads, a notice board where several roads meet, a wayside shrine, a cairn and bench at the top of a pass, and a warning sign before a pillager outpost. Some ruins have an old, half-forgotten road running from them to the nearest road.

Roads go round lakes and steep hillsides, cross a ridge at its saddle and cross a river where it is narrow, straight across. Where a village or landmark can only be reached up a steep slope, a narrow road winds up to it in hairpin bends with level turns. A crossroads that only one road reaches gets a road on from it to the nearest village or road it can get to, and so does a village or landmark that no other road reached. There are no tunnels: a road climbs the hill or goes through a cutting open to the sky, crosses a hollow on an earth bank, and only gets a short stone bridge or a timber trestle over a narrow gully. A tree in the way is cut down whole, crown and all, and lava next to the road sets into obsidian and cobblestone.

1.16.5 and 1.12.2 keep the older, plainer roads, with no fences, walls, gates, stone fades, road styles or roadside places. Four main roads meet near the centre of the Overworld and villages get short turnings. A mountain road can pass under a rock gallery or through a propped tunnel, and on a sheltered coast a road can end at a working pier with a lighthouse you can climb to the beacon.

### Playing

Forge and Fabric builds cover Minecraft **26.3, 26.2, 26.1.2, 1.21.1, 1.20.1, 1.19.2, 1.18.2 and 1.16.5**. For **1.12.2**, choose Forge or Legacy Fabric. **26.3, 26.2, 26.1.2** and **1.21.1** also have NeoForge builds. Fabric on 1.16.5 and later needs the matching Fabric API. The [build table](ports/README.md) lists the tested versions and the oldest ones that work.

Published JARs go on the [Releases page](https://github.com/grodionn/four-winds-roadworks/releases). To try a development build, sign in to GitHub, open a [successful build on `main`](https://github.com/grodionn/four-winds-roadworks/actions/workflows/build.yml?query=branch%3Amain+is%3Asuccess) and unzip the artifact for your Minecraft version and loader. Put the same JAR in `mods/` on the client and on the server. In an existing save, explore new Overworld chunks to find the roads.

Walking or riding along a road the mod has built is 15% faster, and three advancements count the distance you travel on the roads. Roads built before 0.4.0 give no extra speed. The settings are in `config/fourwindsroadworks.properties`, written the first time a world is opened. The road styles can be switched off to get the plainer roads of 0.3.0, and the inns, wells, signs, forgotten roads, roads to the places of structure mods, speed bonus, advancements and other extras each have their own switch.

TerraFirmaCraft is optional. In its Overworld preset, the roads pick up the local soil and stone. TFC has no villages of its own, so its roads run between crossroads, with tracks to pixie villages when Ice and Fire is installed. Inns, notice boards, camps, fords, avenues and roadside plants are left out there. On TFC Classic for 1.12.2, the masonry is andesite, the quays use TFC timber and the beacon burns fuel in a TFC firepit. Which places the roads lead to depends on the structures your world generates. A modpack can add its own to the `fourwindsroadworks:destinations`, `fourwindsroadworks:landmarks` and `fourwindsroadworks:ruins` structure tags. The places of the structure mods named below are in the `fourwindsroadworks:mods/` tags of the same names, and the `fourwindsroadworks:sign/` tags (`tavern`, `temple`, `pillager_outpost`, `swamp_hut` and others) choose what a signpost calls a landmark. A modpack can also choose a modded biome's road style through the biome tags under `fourwindsroadworks:road_style/` (`snowy`, `desert`, `badlands`, `savanna`, `deep_forest`, `wetland`, `jungle` and `cherry`).

Roads are built only in the Overworld, in every biome it has. On NeoForge 1.21.1 they have been checked with Terralith, Tectonic, both of those together, Biomes O' Plenty, Oh The Biomes We've Gone and Regions Unexplored. A superflat, debug or empty sky-block Overworld gets no roads.

Roads also lead to the villages, taverns, temples, witch huts, igloos, mansions, outposts and ruins of structure mods. On NeoForge 1.21.1 and Forge 1.20.1 this has been checked with Dungeons and Taverns, Repurposed Structures, Towns and Towers, ChoiceTheorem's Overhauled Village, YUNG's Better Desert Temples, Better Jungle Temples and Better Witch Huts, Explorify, When Dungeons Arise, Structory (on Forge 1.20.1), Nature's Spirit and Moog's Voyager Structures. A village under the sea or a structure deep underground gets no road. With C2ME, Lithium, Noisium, ModernFix and FerriteCore the roads come out the same as without them, and the trees of Dynamic Trees are cleared from the road like any other. The Lost Cities builds its cities in a dimension of its own, where there are no roads; if you set it to build them in the Overworld, the roads run straight through them.

### Building

For the NeoForge build, install JDK 21 and run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` on Windows. The finished JAR is in `build/libs/`. The 26.x builds need JDK 25 and the Gradle 9 wrapper in `ports/gradle9`, for example `ports/gradle9/gradlew -p ports/neoforge-26.3 build`. [Build history](https://github.com/grodionn/four-winds-roadworks/actions/workflows/build.yml)

For a development client, editable models and reproducible worldgen checks, see [Contributing](CONTRIBUTING.md). If you find a broken stretch, a seed, coordinates and a screenshot make a good [bug report](https://github.com/grodionn/four-winds-roadworks/issues/new/choose).

The code and original artwork are available under the [MIT licence](LICENSE).
