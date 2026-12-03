# Editing the wayposts

[The waypost drawing](../tools/draw_waypost.py) makes the models, their texture and the two `.bbmodel` files. Edit it and run `python tools/draw_waypost.py` (it needs Pillow). Open either `.bbmodel` in Blockbench to look at the result; the texture is inside the file, and the next run of the script overwrites it.

In the game a waypost is drawn from parts under [models/block](../src/main/resources/assets/fourwindsroadworks/models/block): a post that stands still, the arms, and the plaque. `WaypostSway` moves the arms and the plaque when somebody bumps into them with their head. The 1.12.2 builds use the two whole models, which do not move. When you move a board, also change the lettering in `WaypostRenderer` and the sizes in `WaypostSway`.
