<h1><img src="src/main/resources/four-winds.png" width="64" height="64" align="absmiddle" alt=""> Grodion's Four Winds Roadworks</h1>

**Developed with AI assistance. Screenshots are in-game captures, colour-graded; the title card was drawn by script.**

[Installation](#playing) · [Gallery](docs/gallery/README.md) · [Report an issue](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) · [Contributing](CONTRIBUTING.md) · [Russian edition](README.ru.md)

Four Winds Roadworks lays roads across the Overworld that go from one place to another: between villages, crossroads and landmarks. Open country gets a signposted crossroads every few hundred blocks, and trunk roads link them up. If there is no village at spawn and the ground there is dry and level, you get a crossroads near spawn.

[![The Four Winds Roadworks title over a trader and two llamas crossing a stone bridge at sunset](art/four-winds-header.jpg)](docs/gallery/README.md)

What gets built on 1.18.2 and newer:

- Trunk roads, 5 blocks wide, between crossroads and distant villages.
- Lanes, 4 blocks wide, between neighbouring villages. A lane that reaches a trunk road joins it at a junction.
- Tracks, 3 blocks wide, out to outposts, temples and witch huts.
- A roofed wooden signpost where a road leaves a crossroads or a village, with the place at the other end and the distance to it. On 1.16.5 and later, its hanging plaque swings when you bump it with your head.
- Timber decks over short crossings, with a low earth bank back down to the road. Wider rivers get a row of stone arches on dressed stone piers, mossy at the waterline, with a dressed stone course across the deck over each pier.
- Post-and-rail fences, dry-stone walls and hedges (no hedges in TerraFirmaCraft), a milestone by a main road now and then, a timber gate where a lane enters a village, and the odd roofed bench or mounting stone.

Some straight bits of lane have broken cart ruts with grass between them, and the rest is patchy trodden earth with stones and grass showing through. Next to a stone bridge the road is cobbled between dressed kerbs and fades to gravel, then earth, over the next few dozen blocks. A crossroads gets its own patch of gravel or paving, sometimes with a shelter or mounting steps.

Roads go round lakes and steep hillsides, cross a ridge at its saddle and cross a river where it is narrow, straight across. There are no tunnels: a road climbs the hill or goes through a cutting open to the sky, crosses a hollow on an earth bank, and only gets a short stone bridge over a narrow gully. A tree in the way is cut down whole, crown and all, and lava next to the road sets into obsidian and cobblestone.

1.16.5 and 1.12.2 keep the older, plainer roads, with no fences, walls, gates or stone fades. Four main roads meet near the centre of the Overworld and villages get short turnings. A mountain road can pass under a rock gallery or through a propped tunnel, and on a sheltered coast a road can end at a working pier with a lighthouse you can climb to the beacon.

### Playing

Forge and Fabric builds cover Minecraft **26.3, 26.2, 26.1.2, 1.21.1, 1.20.1, 1.19.2, 1.18.2 and 1.16.5**. For **1.12.2**, choose Forge or Legacy Fabric. **26.3, 26.2, 26.1.2** and **1.21.1** also have NeoForge builds. Fabric on 1.16.5 and later needs the matching Fabric API. The [build table](ports/README.md) lists the tested versions and the oldest ones that work.

Published JARs go on the [Releases page](https://github.com/grodionn/four-winds-roadworks/releases). To try a development build, sign in to GitHub, open a [successful build on `main`](https://github.com/grodionn/four-winds-roadworks/actions/workflows/build.yml?query=branch%3Amain+is%3Asuccess) and unzip the artifact for your Minecraft version and loader. Put the same JAR in `mods/` on the client and on the server. In an existing save, explore new Overworld chunks to find the roads.

TerraFirmaCraft is optional. In its Overworld preset, the roads pick up the local soil and stone. TFC has no villages of its own, so its roads run between crossroads, with tracks to pixie villages when Ice and Fire is installed. On TFC Classic for 1.12.2, the masonry is andesite, the quays use TFC timber and the beacon burns fuel in a TFC firepit. Which places the roads lead to depends on the structures your world generates. A modpack can add its own to the `fourwindsroadworks:destinations` and `fourwindsroadworks:landmarks` structure tags.

Roads are built only in the Overworld, in every biome it has. On NeoForge 1.21.1 they have been checked with Terralith, Tectonic, both of those together, Biomes O' Plenty, Oh The Biomes We've Gone and Regions Unexplored. A superflat, debug or empty sky-block Overworld gets no roads.

### Building

For the NeoForge build, install JDK 21 and run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` on Windows. The finished JAR is in `build/libs/`. The 26.x builds need JDK 25 and the Gradle 9 wrapper in `ports/gradle9`, for example `ports/gradle9/gradlew -p ports/neoforge-26.3 build`. [Build history](https://github.com/grodionn/four-winds-roadworks/actions/workflows/build.yml)

For a development client, editable models and reproducible worldgen checks, see [Contributing](CONTRIBUTING.md). If you find a broken stretch, a seed, coordinates and a screenshot make a good [bug report](https://github.com/grodionn/four-winds-roadworks/issues/new/choose).

The code and original artwork are available under the [MIT licence](LICENSE).
