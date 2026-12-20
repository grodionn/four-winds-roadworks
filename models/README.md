# Editing the wayposts

The two wayposts are edited by hand in [Blockbench](https://www.blockbench.net): `village_waypost.bbmodel` and `crossroads_waypost.bbmodel`. Both use one texture, [waypost.png](../src/main/resources/assets/fourwindsroadworks/textures/block/waypost.png), 64 × 64. The projects link to that file, so painting in Blockbench and saving the texture changes the file the game loads.

After saving a project, run `python tools/export_waypost.py` and commit the projects, the texture and the models it writes under [models/block](../src/main/resources/assets/fourwindsroadworks/models/block). The export only converts: it draws nothing and changes neither the projects nor the texture.

## Parts

In the game a waypost is drawn from parts, so that `WaypostSway` can move the arm and the plaque when somebody bumps into them with their head. Each part is a top group in the project:

| Group | Village | Crossroads | In the game |
| --- | --- | --- | --- |
| `post` | post, bosses and roof | post, bosses and roof | stands still |
| `arm` | the arm with its strap and strut | | shivers |
| `plaque` | the hanging plaque and its chains | | swings |
| `arm_east`, `arm_west`, `arm_south`, `arm_north` | | the four arms | shiver |

Every box has to be inside one of these groups. Groups inside them only keep the model tidy and can be named anything.

At a crossroads the game draws `arm_east` four times, turned and set at two heights, so `arm_east` is the arm to edit. The archived 1.12.2 builds draw the whole model and do not move it; they show the other three arms as they are in the project. If those differ from `arm_east`, the export says so: delete them, duplicate `arm_east` and turn the copies.

## Limits

- A box can be turned about one axis only, by 22.5 or 45 degrees either way. The export stops with the name of a box that breaks this.
- Boxes have to stay between -16 and 32 on every axis.
- When you move or resize a board, also change the lettering in `WaypostRenderer` and the sizes in `WaypostSway`: the text and the swing do not follow the model.
