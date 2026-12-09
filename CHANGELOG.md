# Changelog

## 0.6.1

- **Via Romana counts the rammer roads.** The road blocks a rammer lays count as paths for Via Romana's fast travel between signs on every build Via Romana exists for. On Forge 1.19.2, where only the older Via Romana 1.1.3 exists, they did not count before. Via Romana 2.2 on 1.21.1 and 1.20.1 already counted them, and the generated roads; now they stay counted when a server trims Via Romana's list of path blocks.
- **Existing worlds** keep exactly the same roads.

## 0.6.0

- **Rammers on every version.** The rammers, the paving, the paving pack and the road blocks, until now only on NeoForge 1.21.1, are on NeoForge, Forge and Fabric for 26.3, 26.2, 26.1.2, 1.21.1, 1.20.1, 1.19.2 and 1.18.2, on Forge and Fabric 1.16.5 and on Forge 1.12.2. Legacy Fabric 1.12.2 has none: that loader has no block-break event, so a claim mod could not stop a rammer. They lay the same roads and use the same paving, recipes and settings everywhere. With TerraFirmaCraft they are made from TFC materials on Forge 1.12.2, 1.18.2 and 1.20.1 and on NeoForge 1.21.1.
- **Rammers without the generated roads, everywhere.** The `roads` setting and the `generateFourWindsRoads` game rule now work on every build. On Minecraft 26.x the game rule is called `fourwindsroadworks:generate_four_winds_roads`, as rule names there can't have capital letters. 1.12.2 has no Game Rules screen, so set it there with `/gamerule`.
- **Minecraft 1.12.2 has no block tags.** There the lists of what a rammer may pave are the `roadToolSoft`, `roadToolRock` and `roadToolNever` settings, and other mods' soil and rock count by their material and, on Forge, by the ore dictionary.
- **Where the older versions differ.** On 1.16.5 there are no TerraFirmaCraft recipes, as TFC has no 1.16.5 release. On Forge 1.12.2 the paving pack can't be filled or emptied in the creative inventory screen.
- **Claims of Open Parties and Claims stop a rammer** on NeoForge 1.21.1. That mod guards only blocks placed into air, so a rammer could pave the ground inside another player's claim. A rammer now asks to break the ground before it lays road on it, on Forge and NeoForge as on Fabric. Open Parties and Claims and Flan were checked on NeoForge 1.21.1 and on Fabric 1.21.1 and 1.20.1.
- **A worn-out rammer counts as broken** in the player's statistics on NeoForge 1.21.1, as any tool does.
- **Existing worlds** keep exactly the same roads. A paving pack and its contents carry over when a world is updated from 1.20.1 to 1.21.1.

## 0.5.1

- **Rammers after spectator mode** (NeoForge 1.21.1). A player who switched from spectator to creative mode was left flying at ground level, and a rammer laid nothing while they walked on. Flying with your feet on the ground now lays road; flying above it still lays none.
- **Existing worlds** keep exactly the same roads.

## 0.5.0

- **Lay a road yourself with a rammer** (NeoForge 1.21.1). Four rammers lay the roads the mod builds as you walk, run or jump: the wooden one a track of trodden earth 3 blocks wide, the stone one a gravel lane 4 blocks wide, the iron one a cobbled road 5 blocks wide and the diamond one a stone-brick highway 5 blocks wide, with a kerb or verge and worn, mossy and mended patches, all from vanilla blocks. Use a rammer once to start and again to stop. A higher grade takes over a lower one it crosses.
- **Paving.** Each block of road uses one piece of paving: roadbed (dirt, sand and gravel) for the wooden and stone rammers, setts (cobblestone and roadbed) for the iron one and paving bricks (stone bricks and setts) for the diamond one. Paving is only material and can't be placed. A paving pack, sewn from six leather and two string, holds nine stacks of paving and nothing else; fill and empty it with right-click, as with a bundle, and the rammer takes from it when you have no loose paving. The rammers and paving have a creative tab of their own.
- **The road follows the ground.** A rammer only turns the top blocks into road where they lie and never digs out or adds a block. Only earth, sand, gravel, clay and mud become road, and natural rock as well for the iron and diamond rammers. Other mods' soils count through the common tags, and modpacks can change the list with the `fourwindsroadworks:rammer/soft`, `rammer/rock` and `rammer/never` block tags. Breaking a road block gives back the ground it was made from, so nothing is gained by laying and breaking road.
- **Safe on servers.** A rammer works only where the player could break and place blocks by hand, so claims, colonies and spawn protection stop it, and block-logging mods record each block. Operators can stop every rammer with `/fourwinds rammers off`, and `logs/fourwinds-rammers.log` records who laid which stretch. A rammer wears by one for each block of road, mends on an anvil with what it was made of and takes Unbreaking and Mending.
- **TerraFirmaCraft.** With TFC the rammers are made from lumber, cobblestone, wrought iron or steel, and roadbed, setts and paving bricks take TFC dirt, sand, gravel, cobblestone and bricks.
- **Settings.** `roadTools`, `roadToolPaving`, `roadToolBudget`, `roadToolSlowdown` and `roadToolLog` switch the rammers off, change how much paving they use, limit how much of each server tick they take and turn off their log. With `roadToolEarthworks=true` a rammer keeps an even grade instead, digging through rises and banking up hollows with earth from your inventory.
- **Rammers without the generated roads.** The new `roads` setting, on every build from 1.18.2, stops roads from being built in new chunks. On NeoForge 1.21.1 a single-player world can also turn off the `generateFourWindsRoads` game rule when it is created.
- **Translations.** The mod's text is now also in German, Spanish, French, Italian, Dutch, Polish, Brazilian Portuguese, Turkish, Ukrainian, Japanese, Korean and Chinese (simplified and traditional), on 1.16.5 and later.
- **Existing worlds** keep exactly the same roads. The rammers add nothing to world generation.

## 0.4.1

- **Roads with C2ME.** With C2ME installed no road was built at all, because the mod could not read the lie of the land from a world generator that C2ME had compiled. It now asks that generator directly, and the roads come out the same as without C2ME.
- **No more tracks to temples that are not there.** YUNG's Better Desert Temples, Better Jungle Temples and Better Witch Huts switch off the vanilla temples and huts, but a track could still lead to where one would have stood. Tracks now lead to YUNG's temples and huts instead.
- **Roads to the places of structure mods.** Lanes now also join the villages of Dungeons and Taverns, and tracks lead to the taverns of Dungeons and Taverns, Explorify and When Dungeons Arise, and to the temples, witch huts, igloos, mansions and outposts of Repurposed Structures, Towns and Towers and CTOV. A signpost names a tavern, a temple or an outpost for what it is. A forgotten road can start at the ruins of Dungeons and Taverns, Repurposed Structures, Explorify and Structory. The villages of CTOV, Towns and Towers, Repurposed Structures and Nature's Spirit were already joined, but one under the sea or deep underground no longer gets a road.
- **For modpacks.** The places from other mods are listed in the `fourwindsroadworks:mods/destinations`, `mods/landmarks` and `mods/ruins` structure tags, and the `fourwindsroadworks:sign/` tags choose what a signpost calls a landmark (`tavern`, `temple`, `pillager_outpost`, `swamp_hut` and so on). The new `modPlaces` setting turns them all off.
- **Existing worlds** without structure mods keep exactly the same roads. With structure mods, new chunks can get roads to their places, and a track to a vanilla temple that YUNG's removed stops at the edge of the land you have already explored. Set `modPlaces=false` in `config/fourwindsroadworks.properties` to keep the roads of 0.4.0.

## 0.4.0

- **Roads that fit the land.** On 1.18.2 and later each road takes its look from the country it crosses: packed snow with marker poles, sand tracks with sandstone ruts, double ruts across the savanna, soft forest rides, log roads through wetland, and mossy jungle trails that turn into broken temple paving near a jungle temple. Main roads stay paved for longer, little-used tracks are overgrown, and some trunk roads are old imperial highways with dressed paving, dry ditches and milestones that give the distance to the next crossroads. Fences and walls use the local wood and stone, and villages get trees, lamps and a board by the gate.
- **Places along the way.** Inns with a stable halfway along long roads (caravan camps in the desert), wells at crossroads, notice boards, wayside shrines, cairns at the top of a pass and warning signs before pillager outposts.
- **New bridges and crossings.** Covered bridges in snowy country and deep forest, timber trestles over deep gullies, fords over shallow streams, more clearly arched stone bridges on main roads, and a keeper's hut by long bridges.
- **Mountain roads, onward roads and forgotten roads.** A village or landmark that could only be reached up a steep slope now gets a narrow road winding up to it in hairpin bends. A crossroads that only one road reached gets a road on to the nearest village or road it can get to, so fewer roads stop in open country, and villages and landmarks that no road reached get one too. Some ruins have an old road leading from them to the nearest road. Roads that were built before stay exactly where they were.
- **Faster on the road.** Walking or riding on a road the mod built is 15% faster, and three advancements count the distance travelled on the roads. Roads generated before this version give no bonus.
- **A settings file.** `config/fourwindsroadworks.properties` switches the road styles and each of the extras on or off and sets the speed bonus. With the styles off, new chunks get the same roads as 0.3.0.
- **For modpacks.** A biome from another mod can be given a road style through the `fourwindsroadworks:road_style/` biome tags, and the new `fourwindsroadworks:ruins` structure tag chooses which ruins can have a forgotten road.
- **Older loaders on Minecraft 26.x.** The 26.3, 26.2 and 26.1.2 builds of 0.3.0 asked for the newest NeoForge, Forge, Fabric Loader and Fabric API of the day they were built, so a modpack on a slightly older loader could not load them. They now start on the first stable NeoForge and the first Forge of each Minecraft release, and on the first Fabric API made for it. The [build table](ports/README.md) lists the oldest versions.
- **Tidier code.** The code was reorganised to be easier to work on. The 1.18.2 and later builds no longer carry the lighthouse drawings and a biome tag they never used. The lighthouses stay on 1.16.5 and 1.12.2. Every build now checks that the route planner still lays the same lines, so a later patch release cannot move roads by accident.
- **Existing worlds** keep working. The roads run along the same lines, but new chunks get the new look, so where explored and new chunks meet a road can change its surface or roadside from one chunk to the next. A new mountain, onward or forgotten road can also begin at the edge of the land you have already explored. Switch the styles off in the settings file if that matters to you.

## 0.3.0

- **Minecraft 26.2 and 26.1.2.** New builds for NeoForge, Forge and Fabric.
- **Better river and shore crossings.** A road keeps to the land beside a shore instead of running along it on a bridge, and swings round to cross a river square. A road that could only cross at a long slant is not built.
- **New signposts.** A signpost has a roof and hanging boards. On 1.16.5 and later the boards swing when you bump them with your head.
- **Closed worlds leave memory.** Before, every world you opened stayed in memory until you quit the game.
- **A failing road no longer stops the world from loading.** If a road cannot be worked out, for example because of another mod's structure, it is left out and the log says why.
- **No more freeze while a world loads.** Working out the roads could leave the game waiting for itself: on 1.18.2, 1.19.2 and 1.20.1, and on any version from 1.18.2 to 26.2 where the game has a single thread for building chunks.
- **Ground is recognised on 1.18.2.** One block that 1.18.2 does not have kept the whole list of ground blocks from loading there.
- **TerraFirmaCraft worlds load on Forge 1.20.1.** The roads were added to its biomes twice, and the game refused to make the world.
- **Roads no longer clash with villages being built.** On most versions, planning a road to a village while the game built another one could fail, and the road was lost or an error reached the game.
- **Older loaders are accepted.** For 1.18.2 to 1.21.1 the mod no longer asks for one of the newest loader or Fabric API versions. The [build table](ports/README.md) lists the oldest ones it starts on.
- **Existing worlds** keep working, but some roads take a different line than in 0.2.0. Where chunks explored before the update meet new ones, a road can end or jump sideways. Back up the world first if that matters to you.

## 0.2.0

- **Minecraft 26.3.** New builds for NeoForge, Forge and Fabric. The roads, bridges and 3D signposts look and work the same as on 1.21.1. TerraFirmaCraft has not been tested on 26.3 yet.
- **Much less lag while exploring.** The mod slows down new chunks far less than before, most of all with big terrain mods. Walking 1,280 blocks into a new Terralith and Tectonic world on four cores took 191 seconds with 0.1.0 and 126 seconds without the mod. It now takes 137. The area round a new spawn loads in 32 seconds instead of 73. In vanilla worlds the extra time the mod adds is about halved.
- **No more lava lakes across roads.** Before, whether a lava lake appeared next to a road depended on the order the chunks loaded in, and the road there could come out different each time. Now a lava lake is simply not placed where it would reach a planned road.
- **Pumpkins and melons** in a road's way are cleared, instead of being left standing in the middle of the road.
- **Existing worlds** keep working. A seed gives the same roads as 0.1.0, except next to those lava lakes and pumpkin patches.

## 0.1.0

First public release.

- On 1.18.2 and later, every road leads somewhere. Open country has a signposted crossroads every few hundred blocks, one close to the world spawn unless a village stands there, and trunk roads join them across the land. Villages are joined to their nearest neighbours, a village road joins a trunk road where it meets one, and tracks lead to outposts, temples, witch huts, igloos and mansions. A road winds round lakes and steep hillsides and crosses a ridge at its saddle. It follows the lie of the land, climbing in gentle steps or running through an open cutting rather than a tunnel, and crossing a hollow on an earth bank. A tree in its way is felled whole, and lava beside it sets into obsidian and cobblestone. It crosses water at a narrow point, square to the banks where it can. The terrain is read from the world generator, so the roads come out the same in any exploration order. Roads are built only in the Overworld, in every biome, including those of world generation mods, and never in a superflat or empty sky-block world. On 1.16.5 and 1.12.2, four main roads cross the Overworld with village turnings, and a road can end at a timber pier, some with a lighthouse. Inland, the routes cross bridges and pass through supported tunnels. Quieter stretches have the occasional roofed bench or mounting stone.
- Country lanes follow dry ground where they can. Carts have worn two ruts into them, and low bridge approaches come back to the bank. On 1.18.2 and later, broken ruts run along some straight stretches with grass between them, the rest of a lane is trodden earth in uneven patches, and fences, dry-stone walls and hedges line stretches of open road. Roads have the occasional milestone, and a lane often enters a village under a timber gate. Stone bridges stand on dressed piers, mossy at the waterline. Beside them, cobbles between dressed kerbs fade to gravel and earth over several dozen blocks. Crossroads have their own gravel or stone apron, and a lane in a cutting has sloped banks. Timber shelters have a pitched roof and a bench. The stone mounting steps rise by half a block at a time.
- Forge and Fabric builds cover Minecraft 1.16.5, 1.18.2, 1.19.2, 1.20.1 and 1.21.1. Minecraft 1.12.2 has separate builds for Forge and Legacy Fabric. The NeoForge build targets 1.21.1.
- TerraFirmaCraft support includes Classic on Forge 1.12.2, TFC on Forge 1.18.2 and 1.20.1, and TFC on NeoForge 1.21.1. In Classic, masons use andesite and the side roads use local gravel and soil.
- The source code and original artwork are available under the MIT licence.

Use the same Minecraft version and loader on the client and server. Roads generate as you explore new Overworld chunks. The [build table](ports/README.md) lists the tested loaders, Fabric API versions and TerraFirmaCraft dependencies.
