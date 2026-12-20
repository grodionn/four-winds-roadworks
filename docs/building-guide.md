# Design notes for the 0.7.0 roadside buildings

These notes compare the 0.6.1 buildings with the initial design brief. For what shipped in the candidate, see the [changelog](../CHANGELOG.md) and [gallery](gallery/README.md).

Why it exists: the covered bridge in the 0.6.1 gallery shoot is a box of orange planks. It has flat walls with two holes for windows, a bare triangle of stairs on each gable and no eaves at the ends. It looks like a schoolkid built it. The rest of the roadside places share the same faults to a lesser degree: everything is built flat.

## What I learned

The points that changed how I see our structures:

1. **A building is read first by its silhouette and its shadows, not by its blocks.** From twenty blocks away, all that shows is the outline, the eave's shadow on the wall and the dark holes of openings. Our structures have no eave shadow and a box outline, so they read as boxes however good the blocks are.
2. **Every roof overhangs on all four sides, including the gable ends.** One block on small buildings, one or two on bridges, inns and gates. A roof that stops at the wall looks stuck on. Our covered bridge, booth, shrine and one end of the inn have no overhang at the gable at all.
3. **The edge of a roof is thick, not a zig-zag.** Under each outer roof stair goes an upside-down stair, so the overhang has a soffit and a straight underside. The edge row is in a darker wood than the roof field, which works as a bargeboard. A ridge gets a cap: slabs, upside-down stairs or a darker cross row, never two bare stairs back to back.
4. **A 45° stack of stairs is the beginner's roof.** Better pitches come from patterns: 22.5° from alternating slabs, or about 35° from a slab, upside-down-stair and stair cycle that rises 5 in 7. Even a plain 45° roof stops looking cheap if its last row before the eave is one step shallower, a kick, which reads as a curve.
5. **Walls are framed first, then filled one block behind the frame.** Posts go every 3 to 5 blocks, with a sill beam and a top plate. The infill (planks of a different wood, or stone below) sits one block back. That gives three planes: plinth, frame and infill. A wall wider than 5 blocks with no change of plane is the main "flat" fault.
6. **A window is a recess with a sill, never a hole.** A pane set back one block, an upside-down stair or slab as the sill, and trapdoor shutters that are not identical on every window. A gap in a plank wall is not a window.
7. **The frame must contrast with the infill by at least two shades.** One wood for walls, gables, eaves and roof (the orange acacia bridge) has no contrast, so no structure shows. Use three to five blocks in roles, about 60 % main, 30 % frame and roof, 10 % accent. Weather them where water runs: the base, corners, eaves and around openings. Never as random speckles, which builders call "smallpox".
8. **No single boxes.** A main mass and one or two smaller masses, each a third to a half of it (porch, lean-to, wing), with ridges at different heights. Odd widths (5, 7, 9) give a single-block ridge and a centred door.
9. **The building sits in the land.** A plinth one block wider than the wall runs down to the ground, steps down a slope and changes material from the wall. Paths reach the door and fade out at their ends. A levelled pad, carved earth around the building and dark exteriors were what the GDMC judges marked down most often in generated settlements.
10. **For generated copies, vary what the eye sees, not block noise.** Copies must differ in outline: length in bays, roof pattern, porch side, chimney place, a wing or none. Randomly swapped blocks make copies that differ on paper and look the same. A builder of procedural content calls this the "10 000 bowls of oatmeal" problem. Structure stays regular: posts, chords, roof planes and eaves are never randomised. Details are drawn at fixed rates: shutters on about 70 % of windows, one prop cluster at the door.
11. **Detail goes where hands and weather meet the building, and the wall fields stay plain.** The way in, openings, eaves, beam ends and the base. Each gets small pieces in small numbers: trapdoors as shutters, upside-down stairs as sills and brackets, a sign or board that says what the building is, a lantern hung from a chain or a beam, a pot of flowers on one sill. A face with only posts and planks reads as unfinished however good its outline is. Further notes and block recipes: `detailing-notes.md`.
12. **Our structures must never cut each other.** Each one places blocks only where the ground is free, so where two of ours overlap, whichever comes first wins and the other is left in pieces. Every structure keeps clear of the others' whole footprint, eaves and lanterns included.

## Rules for every structure

These are the rules a structure must pass before it ships. Each is cheap in blocks.

| # | Rule | Blocks |
| --- | --- | --- |
| R1 | Roof overhang on all sides | 1 block past every wall and gable; 2 on bridges, inns and gates |
| R2 | Thick eave and verge | an upside-down stair under each outer roof stair, edge row in a darker wood |
| R3 | Ridge cap | slab row, darker stair row or upside-down stairs, never bare back-to-back stairs |
| R4 | Pitch is not one flat 45° plane | a kick (last row one step shallower) at least; a 5-in-7 or 22.5° pattern where width allows |
| R5 | Gable in three planes | verge 1 out, log tie beam at eave height, infill 1 back, a vent or window in the middle |
| R6 | Framed walls | log or stripped-log posts every 3 to 5 blocks, sill beam and top plate, infill 1 block back |
| R7 | Windows with depth | pane in the infill plane, sill of upside-down stair or slab, shutters on some |
| R8 | Plinth | stone, 1 to 2 high, 1 wider than the wall, carried down to the ground |
| R9 | Contrast | frame two shades from infill; roof a third material; 3 to 5 blocks per structure |
| R10 | No box | a second mass (porch, lean-to, wing, stair) on every enclosed building |
| R11 | Light | lanterns under eaves and inside covered spaces, so nothing is dark at night |
| R12 | Visible variation | per copy, choose 2 or 3 outline parameters; palettes come from the biome table, never free random |
| R13 | Details where hands and weather meet | the entrance, openings, eaves, beam ends and base get the detail; wall fields stay plain |
| R14 | Every opening finished | a head over it, a sill under it (upside-down stair), shutters (open trapdoors) on most windows |
| R15 | Ends show | beam, plate and chord ends run 1 block past the faces they cross; brackets and knee braces under what they carry |
| R16 | Lights hang from something | a lantern on a chain under a beam end or a tie beam, in pairs at the way in |
| R17 | Says what it is | a name board over a portal, a sign by an inn door, a notice inside a covered bridge |
| R18 | A little life, cared for | one pot of flowers on a sill, 1 to 3 leaves at a corner; never moss on walls, cobwebs or gaps |
| R19 | Never cut | no structure of ours overlaps another of ours: each keeps clear of the others' full footprint, eaves included, and is built whole or not at all |

Where an old version or TerraFirmaCraft lacks a block, it gets a stand-in in the same role, not a missing part. Examples: stripped logs (1.13+) become logs, chains (1.16+) become fences, and lanterns become torches where the palette has no lanterns.

## Our structures, one by one

Each entry says what is wrong now (0.6.1 code) and what I propose. The descriptions below predate implementation.

### Covered bridge (`BridgeDress.cover`, `eaves`, `roofAt`)

Now:
- A single plank wall on each deck edge, 4 high, with a gap at eye height for windows.
- The roof is 45° stairs, one per column, plus one side stair as an eave.
- There is no overhang at the portals, and the gable above each portal is boarded flat.
- One wood for everything, from the region's timber, so acacia comes out orange. It stands on a sandstone-brick base.
- Inside it is 2 or 3 blocks wide.

Proposed, after real covered bridges, whose trusses are what the roof protects:
- **Section.** The body is 2 blocks wider than the deck: the walls stand on beams outside the deck edge, so the carriageway stays the road's width. The roof is the body plus 1 block each side. The bridge reads long and low, with the roof no taller than about 7 or 8 above the deck.
- **Sides in three planes:**
  - log or stripped-log posts at each truss point, every 4 blocks, on a log bottom chord and under a log top chord at eave height;
  - siding 2 high, one block behind the posts;
  - an open strip 1 high under the top chord, where a brace of stairs shows in each panel, so the truss is visible.
- **Windows.** One or two windows with shutters, on one side only. Real bridges had them for light.
- **Portals.**
  - The opening is 3 or 5 wide and 4 high. Its top corners are upside-down stairs, for the segmental-arch look real portals have.
  - The portal face is in another wood or in boards laid sideways, set one block behind a verge that overhangs it by 1 or 2.
  - A lantern on a chain or a name board hangs above the arch.
- **Base.** Stone abutments 1 wider than the body, with short wing walls into the banks and log beam ends showing past the abutment. A cutwater pier under long spans. Sandstone only in deserts.
- **Light.** Lanterns on chains from the tie beams every 4 to 6 blocks.
- **Variation.** By region:
  - siding wood: spruce, dark oak, a weathered pair, or birch for a white bridge;
  - portal shape: square, arched or with a lantern;
  - windows: none, one side, or a ribbon strip.

Code constraint: `RoadClearance` clears logs above the deck, the comment at `BridgeDress.java:163` relies on it, and only planks, stairs, slabs and lanterns may stand there now. Framed walls need logs above the deck, so the clearance must spare the bridge's frame, or the frame must sit outside the cleared tiles.

### Inn (`SiteDrawing.inn`, `INN_ROOF`)

Now:
- A 7 × 6 house with one flat plank plane between corner posts and a beam.
- A 45° roof with no ridge cap. It overhangs the porch, the back and one gable; the other gable is flush.
- Flat plank gables. A near-flat slab lean-to stable.
- Every copy is the same drawing, except the setback, the mirror image and the wood.

Proposed:
- Frame the walls (R6): posts every 3, a sill on a stone plinth 1 wider (R8), infill planks of the second wood, one block back.
- Windows with sills and shutters (R7). A roof with a kick at the eaves, an overhang on all sides with a soffit (R1, R2), a ridge cap (R3), and gables in three planes with a small window (R5).
- Choose 2 or 3 of these per copy (R12):
  - a jettied upper floor on the road side;
  - the stable as a proper lean-to roof in L with a lower ridge;
  - a signboard on a bracket over the door;
  - the chimney on either gable.

### Keeper's booth by long bridges (`BridgeDress.buildBooth`)

Now: a 3 × 3 plank box, a stair roof with flush gables, and deliberately no logs.

Proposed: the same toll-house rules as the inn on a tiny scale.
- A stone plinth and plank walls.
- A roof overhanging all sides with a soffit, so the roof is 5 × 5 over a 3 × 3 body.
- A door with a lantern, and a window with a sill and a shutter facing the road.

### Shelter and mounting steps (`WaysidePlan`, `RoadsideStop.finish`)

Now:
- An open frame on cobble bases with fence posts and log ties.
- A 45° roof with a 1-block overhang and a slab ridge.
- Spruce and cobble everywhere, whatever the region.

Proposed:
- A kick at the eaves and a soffit row (R2, R4).
- Knee braces of upside-down stairs at the post tops.
- Regional wood from the same table as the other places.

This drawing is shared with the 1.16.5 builds (see Constraints).

### Well (`SiteDrawing.well`)

Now: a stone ring, four posts, a 3-wide stair roof and a slab ridge. The desert version has a flat slab cap.

Proposed:
- Two posts on opposite sides with a crossbar and a chain holding a bucket-like block (a lantern or cauldron).
- A small gable roof 2 above the rim, overhanging the ring on all sides.
- A ring of gravel or cobble paving around it.
- The desert well gets a shallow stepped dome or a cloth shade, not a flat cap.

### Shrine and pass cairn (`SiteDrawing.shrine`, `cairn`)

Now:
- The shrine is a 3 × 2 solid block, 5 tall, with a niche and a roof with no overhang.
- The cairn is a 2 × 2 stack that is the same in every copy.

Proposed:
- **Shrine.** A pillar on a stepped base with a niche, a mini roof that overhangs on all sides, and flowers and candles at the foot.
- **Cairn.** An irregular cone of mixed stone with a wider base. Its shape is drawn per copy from a few outlines, never a perfect stack.

### Caravan camp and stalls (`SiteDrawing.camp`)

Now: a flat wool awning on fence posts, barrels, a hearth and a log seat.

Proposed:
- The awning slopes 1 block toward the open side and has two alternating colours as stripes.
- Posts are logs, with fence tops.
- The props stand in one cluster of three at the entrance.

The camp must still fit the shelter footprint.

### Village gate (`RoadsideFurniture.gate`)

Now: two log posts, a cross log and a slab ridge, with a lantern in the middle.

Proposed:
- A lychgate: posts on 1-block stone plinths.
- A small gable roof across the path with a 1-block overhang on both faces.
- Lanterns on chains from the beam ends.
- A short fence or low wall running a few blocks out on each side, so it is a gate in something.

The carriageway headroom of 3 stays.

### Stone bridges, trestles, fords (`BridgeWorks`, `BridgeDress.trestle`, `ford`)

These are closest to good already. The elliptical arches, cutwaters and the trestle's knee braces follow real practice.

Proposed small additions:
- **Stone bridge:**
  - a string course, a row of stair trim 1 proud at deck level;
  - an arch ring in a different stone from the spandrel;
  - cutwaters carried up into a refuge bump in the parapet on main roads.
- **Trestle.** Outer posts lean out 1 block for every 4 of height, with an X brace of stairs on tall bents.
- **Ford.** A marker post at each bank.

### Notice board, signs, small props

- **Notice board.** A small gable roof with an overhang instead of the flat slab cap.
- **Benches and mounting stones.** Always paired with something: a post, a lantern or a tree.

### Lighthouse and pier (legacy worlds only)

The lighthouse drawn by `tools/draw_lighthouse.py` already follows the rules: it is battered and banded, with a gallery and a keeper's store. It is the reference for the others and stays as it is until the Sea stage.

## Constraints from the code

Any redesign must keep these:

- **Road lines never move.** `RouteStabilityCheck` must keep passing. Site and stop placement salts (`RoadSites` :309, :320, :473, :487, :542, :574, :663; `RoadsideStop` :51, :102) must not shift. `RoadSites.reserved` and the inn window feed the 12-row clear zone for fences and milestones, so changing reach or rows moves field boundaries.
- **A new look applies to new chunks only.** Chunks already generated keep the old look. CONTRIBUTING calls a new structure a minor release. Which release a redesign goes in is the owner's decision.
- **Saved data keeps its meaning.** `Site.save` and `RoadsideStop.save` store kind, frame and variant bits in chunk data. A new drawing must read the old variant bits sensibly, because chunks pending across an update rebuild with the new drawing on the old frame.
- **Chunk bounds.** A site building stays within one chunk; only paths, flowers and leads may cross. The shelter fits one chunk, and the camp fits the shelter footprint. Bigger footprints change where sites are accepted, so sites may move or vanish, though roads stay.
- **Headroom.** `RoadClearance` clears 6 blocks over every road tile and removes logs above bridge decks. The gate keeps 3 blocks of carriageway headroom.
- **TerraFirmaCraft.** Only the blocks bound in `RoadMaterials` can be placed: no glass, doors, lanterns, wool, beds or candles. TFC has no inns, boards, fords or camps. Every rule needs a TFC stand-in or must stay off in TFC.
- **1.16.5.** This version shares `WaysidePlan` and `BridgeBay` through an 18-entry block vocabulary.
- **Speed.** Generation must stay potato-fast. Every rule here is a fixed drawing, with no searches and no extra chunk loads; cost grows only with the block count.
- **Pinned tests.** `RoadLayoutCheck.checkWaysideStops` pins shelter cells, `SiteCheck` checks rooms, doors, beds, fire, floating parts and chunk fit, and the lighthouse check compares all 997 block ids. Each of these must be updated together with the drawing it pins.

## How a rebuilt structure is checked

1. `SiteCheck` and the layout checks pass, with the pinned drawings updated on purpose.
2. In game, from 20 blocks away: the outline is not a box, and the roof casts a shadow line on the wall.
3. From the door: three depth planes show (plinth, frame, infill), and the eave has a soffit.
4. Ten copies generated side by side show at least three clearly different outlines.
5. At night nothing inside or under the roof is dark enough for mobs.
6. Each palette is checked in its region: forest, snow, savanna, desert, jungle, cherry and TFC.
7. No structure is cut: a booth, inn, well or lantern next to the rebuilt structure stands whole, and nothing ends at a chunk border.
8. From the approach and from inside, the details of R13–R18 can be seen: a finished portal or door, lit at the way in.
9. The owner looks at before-and-after shots and approves, before the change goes into a release.

## Questions for the owner

1. Is the order right: covered bridge first, then inn and booth, then shelter, well, gate, shrine, cairn, camp and board?
2. May the covered bridge's walls stand outside the deck on beams? That makes the body wider than the road, as on real bridges.
3. Should the old look stay available as a setting, as the roadmap's styles stage plans for road styles?
