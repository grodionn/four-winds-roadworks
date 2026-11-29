# Grodion's mod covers

![Four Winds Roadworks cover at 512 × 512](four-winds-preview.png)

Four Winds uses a field atlas as its cover. The oak waypost sits over a compass set into the oxblood leather. The [64 × 64 original](four-winds.ora) opens in Krita or GIMP. The dial, boards, post, lettering, shadow, binding and fittings can each be edited separately.

For another Grodion's mod, place the [transparent brass frame](cover-frame.png) on top of a 64 × 64 canvas. It includes the clipped corners and the enamel G plate. Use `#4C2938` for the leather surround and leave a few pixels between the subject and the brass. Choose a centrepiece from the new mod, as Four Winds uses its four-way sign.

Export the [in-game PNG](../src/main/resources/four-winds.png) at native size. The 512 × 512 preview is also the project avatar for CurseForge. Each source pixel occupies an 8 × 8 square.

The [title card](four-winds-title.png) uses the cover's palette. Brass capitals with a leather edge spell FOUR WINDS, and ROADWORKS is lettered on an oak signpost arrow. They sit on a leather plaque with a brass frame, clipped corners and a compass rose tooled into the leather. `python tools/draw_title.py OUT.png 6` redraws it, and a different last argument sets the size of each pixel.

The [page header](four-winds-header.jpg) sets the title card over the sky of [the caravan photograph](../docs/gallery/caravan.jpg). Captions and links stay in the page text so they can be read at any screen size.
