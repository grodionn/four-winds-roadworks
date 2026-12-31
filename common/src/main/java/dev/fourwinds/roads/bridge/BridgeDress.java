package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RegionCharacter;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadPaving;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * One choice per crossing. Chunks may build the roof, deck and keeper's booth in any order, so the choice
 * depends only on the route and terrain survey. The booth site is computed lazily.
 */
public final class BridgeDress {
    enum Kind {
        // Keep the original deck and piers. This crossing can still have a booth.
        CLASSIC,
        COVERED,
        TRESTLE,
        FORD,
        LOOK
    }

    /** A booth: three rows along the road from {@code from}, three columns outward from {@code across}. */
    record Booth(int from, int across, int side, int floor) {}

    final Kind kind;
    // First and last deck rows, or the wet rows of a ford.
    final int left, right;
    // Deck Y, or the water surface at a ford.
    final int y;
    // The roof can stop short of the banks.
    final int coverFrom, coverTo, center, width;
    // Fence blocks connect continuously only on straight trestles.
    final boolean square;
    final RegionCharacter.Wood wood;
    // Lantern rows for a roof, stepping stones for a ford.
    private final int[] marks;
    // Side for stepping stones, or the preferred side for a booth.
    final int side;
    final boolean booth;
    final long salt;
    final BridgeLook look;
    private volatile Booth site;
    private volatile boolean sited;

    private BridgeDress(Kind kind, int left, int right, int y, int coverFrom, int coverTo, int center, int width,
            boolean square,
            RegionCharacter.Wood wood, int[] marks, int side, boolean booth, long salt) {
        this(kind, left, right, y, coverFrom, coverTo, center, width, square, wood, marks, side, booth, salt, null);
    }

    private BridgeDress(Kind kind, int left, int right, int y, int coverFrom, int coverTo, int center, int width,
            boolean square,
            RegionCharacter.Wood wood, int[] marks, int side, boolean booth, long salt, BridgeLook look) {
        this.look = look;
        this.kind = kind;
        this.left = left;
        this.right = right;
        this.y = y;
        this.coverFrom = coverFrom;
        this.coverTo = coverTo;
        this.center = center;
        this.width = width;
        this.square = square;
        this.wood = wood;
        this.marks = marks;
        this.side = side;
        this.booth = booth;
        this.salt = salt;
    }

    static BridgeDress look(BridgeLook look, boolean booth, long salt) {
        return new BridgeDress(Kind.LOOK, look.left, look.right, look.level(look.left), 0, -1, 0, 0, look.square,
                RegionCharacter.Wood.SPRUCE, new int[0],
                side(salt), booth, salt, look);
    }

    static BridgeDress classic(int left, int right, int y, long salt) {
        return new BridgeDress(Kind.CLASSIC, left, right, y, 0, -1, 0, 0, false, RegionCharacter.Wood.SPRUCE,
                new int[0], side(salt), true, salt);
    }

    static BridgeDress trestle(int left, int right, int y, boolean square, RegionCharacter.Wood wood, long salt) {
        return new BridgeDress(Kind.TRESTLE, left, right, y, 0, -1, 0, 0, square, wood, new int[0], side(salt), false,
                salt);
    }

    static BridgeDress ford(int first, int last, int water, long salt) {
        var stones = new ArrayList<Integer>();
        for (int t = first + roll(salt, first, 1, 2), i = 0; t <= last; i++) {
            stones.add(t);
            int r = roll(salt + 5, t, i, 100);
            t += r < 18 ? 3 : r < 30 ? 1 : 2;
        }
        return new BridgeDress(Kind.FORD, first, last, water, 0, -1, 0, 0, false, RegionCharacter.Wood.SPRUCE,
                stones.stream().mapToInt(Integer::intValue).toArray(), side(salt), false, salt);
    }

    static BridgeDress covered(int left, int right, int y, int from, int to, int center, int width,
            RegionCharacter.Wood wood,
            boolean booth, long salt) {
        var lamps = new ArrayList<Integer>();
        for (int t = from + 2 + roll(salt + 9, from, 0, 3); t <= to - 2; t += 5 + roll(salt + 9, t, 1, 5))
            lamps.add(t);
        if (lamps.isEmpty()) lamps.add((from + to) / 2);
        return new BridgeDress(Kind.COVERED, left, right, y, from, to, center, width, true, wood,
                lamps.stream().mapToInt(Integer::intValue).toArray(), side(salt), booth, salt);
    }

    BridgeDress withBooth() {
        return new BridgeDress(kind, left, right, y, coverFrom, coverTo, center, width, square, wood, marks, side, true,
                salt, look);
    }

    private static int side(long salt) { return roll(salt + 1, 0, 0, 2) == 0 ? -1 : 1; }

    boolean covers(int t) { return kind == Kind.COVERED && t >= coverFrom && t <= coverTo; }

    /** No parapet under the roof. A framed portal also needs the eave and the first step beyond it clear. */
    boolean clearApproach(int t) {
        if (kind != Kind.COVERED) return false;
        int extra = framed() ? 2 : 0;
        return t >= coverFrom - extra && t <= coverTo + extra;
    }

    boolean carries(int t) { return kind != Kind.FORD || t >= left && t <= right; }

    private boolean marked(int t) {
        for (int m : marks)
            if (m == t) return true;
        return false;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof BridgeDress d && d.kind == kind && d.left == left && d.right == right && d.y == y
                && d.salt == salt;
    }

    @Override
    public int hashCode() { return (int) salt * 31 + left * 17 + right; }

    private static Block wood(RoadMaterials palette, Block wanted, Block spruce) {
        return palette.supports(wanted) ? wanted : spruce;
    }

    private Block planks(RoadMaterials p) { return wood(p, wood.planks(), Blocks.SPRUCE_PLANKS); }

    private Block stairs(RoadMaterials p) { return wood(p, wood.stairs(), Blocks.SPRUCE_STAIRS); }

    private Block slab(RoadMaterials p) { return wood(p, wood.slab(), Blocks.SPRUCE_SLAB); }

    private Block fence(RoadMaterials p) { return wood(p, wood.fence(), Blocks.SPRUCE_FENCE); }

    private static BlockState stair(Block block, Direction facing, boolean upsideDown) {
        return block.defaultBlockState().setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF,
                upsideDown ? Half.TOP : Half.BOTTOM);
    }

    /**
     * Allow vegetation to give way, but leave buildings, banks and nearby roads intact.
     * Cut the whole tree if a trunk is in the way.
     */
    static boolean set(RoadTerrain terrain, Point p, int y, BlockState state, RoadMaterials palette) {
        var pos = new BlockPos(p.x(), y, p.z());
        if (!terrain.reachable(pos)) return false;
        var old = terrain.level.getBlockState(pos);
        if (RoadCompat.hasBlockEntity(old) || terrain.protectedAt(p, y, y, false)) return false;
        if (Trees.woody(old))
            Trees.fell(terrain, pos);
        else if (!(old.isAir() || RoadBlocks.canClear(old) || old.is(BlockTags.LEAVES) || RoadBlocks.water(old)))
            return false;
        terrain.put(p, y, state, palette);
        return true;
    }

    /** Like {@link #set}, except a beam can also cut into the bank. */
    private static boolean bed(RoadTerrain terrain, Point p, int y, BlockState state, RoadMaterials palette) {
        var pos = new BlockPos(p.x(), y, p.z());
        if (terrain.reachable(pos) && !terrain.protectedAt(p, y, y, false)
                && RoadBlocks.naturalGround(terrain.level.getBlockState(pos))) {
            terrain.put(p, y, state, palette);
            return true;
        }
        return set(terrain, p, y, state, palette);
    }

    // Both middle columns have distance zero on an even-width deck.
    private int ridgeDistance(int offset) {
        return width % 2 == 0 ? (offset < 0 ? -offset - 1 : offset) : Math.abs(offset);
    }

    // Zero marks the ridge on an odd-width deck.
    private int towardRidge(int offset) { return width % 2 == 0 ? (offset < 0 ? 1 : -1) : -Integer.signum(offset); }

    private int roofAt(int offset) { return y + 4 + (width + 1) / 2 - ridgeDistance(offset); }

    /**
     * Keep the old roof for worlds with framed buildings disabled.
     * Logs above the lane would be removed by the clearance pass.
     */
    void cover(RoadTerrain terrain, RoadCell c, RoadMaterials palette) {
        if (framed())
            coverFramed(terrain, c, palette);
        else
            coverClassic(terrain, c, palette);
    }

    private void coverClassic(RoadTerrain terrain, RoadCell c, RoadMaterials palette) {
        int t = c.row(), o = c.offset();
        boolean portal = t == coverFrom || t == coverTo;
        boolean wall = o == edge(width, -1) || o == edge(width, 1);
        var board = planks(palette).defaultBlockState();
        int roof = roofAt(o);
        if (wall) {
            // Portal frames stay solid. Leave gaps at eye level between the studs.
            boolean window = !portal && t != coverFrom + 1 && t != coverTo - 1 && Math.floorMod(t - coverFrom, 4) != 0
                    && blotch(salt + (o < 0 ? 11 : 13), t, 0) > 40;
            for (int h = 1; h <= 4; h++)
                if (h != 2 || !window) set(terrain, c.point(), y + h, board, palette);
        } else if (portal) {
            for (int h = y + 5; h < roof; h++)
                set(terrain, c.point(), h, board, palette);
        }
        int up = towardRidge(o);
        var top = up == 0 ? slab(palette).defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)
                : stair(stairs(palette), RoadBlocks.direction(!c.route().eastWest(), up), false);
        set(terrain, c.point(), roof, top, palette);
        if (!wall && !portal && marked(t) && terrain.materials.usesLanterns()
                && o == (width % 2 == 0 ? (roll(salt + 7, t, 0, 2) == 0 ? -1 : 0) : 0))
            set(terrain, c.point(), roof - 1,
                    Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true), palette);
    }

    // The eaves: one stair beyond each wall, level with the top plate.
    private boolean eaves(RoadTerrain terrain, Route route, RoadMaterials palette) {
        boolean placed = false;
        for (int t = coverFrom; t <= coverTo; t++)
            for (int s = -1; s <= 1; s += 2) {
                int o = s < 0 ? edge(width, -1) - 1 : edge(width, 1) + 1;
                Point p = route.eastWest() ? new Point(t, center + o) : new Point(center + o, t);
                if (!terrain.owns(p)) continue;
                placed |= set(terrain, p, roofAt(o),
                        stair(stairs(palette), RoadBlocks.direction(!route.eastWest(), towardRidge(o)), false),
                        palette);
            }
        return placed;
    }

    // A covered crossing is a sequence of frames, visible through both sides. Keep logs out of the gables
    // over the carriageway. The last clearance pass removes logs there.
    private static final int PANEL = 4;

    private static boolean framed() { return RoadConfig.NEW_BUILDINGS.get(); }

    /** Use spruce siding in dark oak regions so the frame still stands out. */
    private RegionCharacter.Wood sidingWood() {
        return wood == RegionCharacter.Wood.DARK_OAK ? RegionCharacter.Wood.SPRUCE : wood;
    }

    private Block siding(RoadMaterials p) { return wood(p, sidingWood().planks(), Blocks.SPRUCE_PLANKS); }

    private RegionCharacter.Wood frameWood() {
        return sidingWood() == RegionCharacter.Wood.SPRUCE ? RegionCharacter.Wood.DARK_OAK
                : RegionCharacter.Wood.SPRUCE;
    }

    /**
     * {@link Trees#fell} follows connected logs.
     * Stripped posts keep it from taking the bridge with a nearby tree.
     */
    private Block frameLog(RoadMaterials p) {
        return wood(p, frameWood().strippedLog(), Blocks.STRIPPED_SPRUCE_LOG);
    }

    private Block framePlanks(RoadMaterials p) { return wood(p, frameWood().planks(), Blocks.SPRUCE_PLANKS); }

    private Block frameStairs(RoadMaterials p) { return wood(p, frameWood().stairs(), Blocks.SPRUCE_STAIRS); }

    private Block frameSlab(RoadMaterials p) { return wood(p, frameWood().slab(), Blocks.SPRUCE_SLAB); }

    /** Omit optional details that the active palette can't supply. */
    private Block frameDetail(RoadMaterials p, Block spruce, Block darkOak) {
        Block wanted = frameWood() == RegionCharacter.Wood.DARK_OAK ? darkOak : spruce;
        return p.supports(wanted) ? wanted : null;
    }

    private static final BlockState HANGING_LANTERN = RoadCompat.hangingLantern();

    private int lanternSide() { return roll(salt + 43, 0, 0, 2) == 0 ? -1 : 1; }

    private int wallOffset(int s) { return edge(width, s) + s; }

    private int eaveOffset(int s) { return edge(width, s) + 2 * s; }

    private int eaveDistance() { return ridgeDistance(eaveOffset(1)); }

    private boolean onDeck(int o) { return o >= edge(width, -1) && o <= edge(width, 1); }

    private int bays() { return Math.max(1, Math.round((coverTo - coverFrom) / (float) PANEL)); }

    /** Spread the posts evenly between the two portals to avoid a short last bay. */
    private int postRow(int k) {
        return coverFrom + Math.round(k * (coverTo - coverFrom) / (float) bays());
    }

    /** A post belongs to the bay that starts there. */
    private int bay(int t) {
        int k = 0;
        while (k < bays() - 1 && postRow(k + 1) <= t)
            k++;
        return k;
    }

    private boolean post(int t) { return t >= coverFrom && t <= coverTo && (t == coverTo || postRow(bay(t)) == t); }

    private static BlockState log(Block block, Direction.Axis axis) {
        return block.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    private static BlockState slabOf(Block block, SlabType type) {
        return block.defaultBlockState().setValue(SlabBlock.TYPE, type);
    }

    /** The end trim projects one row past the truss. A wider deck leaves room for one more stair. */
    private void framedRoof(RoadTerrain terrain, Point p, int o, boolean eastWest, boolean verge,
            RoadMaterials palette) {
        int d = ridgeDistance(o), i = eaveDistance() - d;
        if (i == 0) {
            set(terrain, p, y + 5, slabOf(frameSlab(palette), SlabType.TOP), palette);
        } else if (d == 0) {
            set(terrain, p, y + 7, framePlanks(palette).defaultBlockState(), palette);
            set(terrain, p, y + 8, width % 2 == 0 ? slabOf(frameSlab(palette), SlabType.BOTTOM)
                    : framePlanks(palette).defaultBlockState(), palette);
        } else {
            var face = RoadBlocks.direction(!eastWest, towardRidge(o));
            Block shingle = verge ? frameStairs(palette) : wood(palette, sidingWood().stairs(), Blocks.SPRUCE_STAIRS);
            set(terrain, p, y + 5 + i, stair(shingle, face, false), palette);
            if (verge && i >= 2)
                set(terrain, p, y + 4 + i, stair(frameStairs(palette), face.getOpposite(), true), palette);
        }
    }

    private void coverFramed(RoadTerrain terrain, RoadCell c, RoadMaterials palette) {
        int t = c.row(), o = c.offset(), d = ridgeDistance(o);
        boolean ew = c.route().eastWest(), portal = t == coverFrom || t == coverTo;
        Point p = c.point();
        if (post(t)) {
            set(terrain, p, y + 5, framePlanks(palette).defaultBlockState(), palette);
            if (o == edge(width, -1) || o == edge(width, 1))
                set(terrain, p, y + 4, stair(frameStairs(palette), RoadBlocks.direction(!ew, Integer.signum(o)), true),
                        palette);
            if (!portal && o == middle() && bay(t) % 2 == 1 && terrain.materials.usesLanterns())
                set(terrain, p, y + 4, HANGING_LANTERN, palette);
        }
        // Use a centre post only on odd-width decks.
        if (portal || t == coverFrom + 1 || t == coverTo - 1) {
            boolean king = width % 2 != 0 && d == 0;
            BlockState panel = siding(palette).defaultBlockState();
            if (portal && d > 0 && eaveDistance() - d == 2)
                panel = stair(frameStairs(palette), RoadBlocks.direction(!ew, towardRidge(o)), false);
            if (king && portal) panel = framePlanks(palette).defaultBlockState();
            set(terrain, p, y + 6, panel, palette);
            if (d == 1 && width % 2 != 0)
                set(terrain, p, y + 7,
                        portal ? stair(frameStairs(palette), RoadBlocks.direction(!ew, towardRidge(o)), false)
                                : siding(palette).defaultBlockState(),
                        palette);
        }
        framedRoof(terrain, p, o, ew, false, palette);
    }

    /** On an even deck, use the middle column on the lantern side for the ridge. */
    private int middle() {
        return width % 2 != 0 ? 0 : (lanternSide() < 0 ? -1 : 0);
    }

    private Point at(Route route, int t, int o) {
        return route.eastWest() ? new Point(t, center + o) : new Point(center + o, t);
    }

    /** Build the roof overhang and fittings outside the deck footprint. Each chunk writes its own columns. */
    private boolean framedFittings(RoadTerrain terrain, Route route, RoadMaterials palette) {
        boolean handledColumn = false;
        boolean eastWest = route.eastWest();
        var along = RoadBlocks.axis(eastWest);
        for (int t = coverFrom - 1; t <= coverTo + 1; t++) {
            if (!route.contains(t)) continue;
            boolean verge = t < coverFrom || t > coverTo;
            for (int o = eaveOffset(-1); o <= eaveOffset(1); o++) {
                Point p = at(route, t, o);
                if (!terrain.owns(p) || onDeck(o) && !verge) continue;
                int s = o < 0 ? -1 : 1;
                var inward = RoadBlocks.direction(!eastWest, -s);
                if (o == wallOffset(s)) {
                    // Extend the beams one row past the portal so the ends show under the roof.
                    bed(terrain, p, y, log(frameLog(palette), along), palette);
                    set(terrain, p, y + 5, log(frameLog(palette), along), palette);
                    if (!verge) wall(terrain, p, t, s, eastWest, palette);
                }
                if (o == eaveOffset(s) && post(t))
                    set(terrain, p, y + 4, stair(frameStairs(palette), inward, true), palette);
                if (o == wallOffset(s) && verge && terrain.materials.usesLanterns()) {
                    Block chain = BlockIds.first("minecraft:iron_chain", "minecraft:chain");
                    if (chain != null) set(terrain, p, y + 4, chain.defaultBlockState(), palette);
                    set(terrain, p, chain != null ? y + 3 : y + 4, HANGING_LANTERN, palette);
                }
                framedRoof(terrain, p, o, eastWest, verge, palette);
                handledColumn = true;
            }
        }
        return handledColumn;
    }

    /** Keep the river visible from both banks. The rail forms one continuous cap below the opening. */
    private void wall(RoadTerrain terrain, Point p, int t, int s, boolean eastWest, RoadMaterials palette) {
        if (post(t)) {
            for (int h = 1; h <= 4; h++)
                set(terrain, p, y + h, log(frameLog(palette), Direction.Axis.Y), palette);
            set(terrain, p, y - 1, stair(frameStairs(palette), RoadBlocks.direction(!eastWest, -s), true), palette);
        } else {
            set(terrain, p, y + 1, siding(palette).defaultBlockState(), palette);
            set(terrain, p, y + 2, slabOf(frameSlab(palette), SlabType.BOTTOM), palette);
            int k = bay(t), first = postRow(k), last = postRow(k + 1);
            if (last - first > 2 && (t == first + 1 || t == last - 1))
                set(terrain, p, y + 4, stair(frameStairs(palette),
                        RoadBlocks.direction(eastWest, t == first + 1 ? -1 : 1), true), palette);
        }
    }

    static void trestle(RoadTerrain terrain, RoadCell c, BridgeBay bay, RoadMaterials palette, BridgeDress dress) {
        var survey = terrain.survey(c.route());
        boolean ew = c.route().eastWest();
        int t = c.row(), o = c.offset();
        boolean bent = bay.support(t);
        Block deckWood = dress != null ? dress.planks(palette) : Blocks.SPRUCE_PLANKS;
        Block stairWood = dress != null ? dress.stairs(palette) : Blocks.SPRUCE_STAIRS;
        BlockState surface;
        if (c.rise() != 0)
            surface = RoadPaving.floorState(c, stairWood);
        else if (bent && bay.right() - bay.left() >= 5)
            surface = RoadBlocks.timber(RoadBlocks.axis(!ew));
        else if (c.edgeTile())
            surface = RoadBlocks.timber(RoadBlocks.axis(ew));
        else
            surface = deckWood.defaultBlockState();
        terrain.put(c.point(), c.y(), surface, palette);
        if (c.parapet()) {
            // The rail joins along the deck. A deck that steps sideways keeps the slab coping of 0.3 instead.
            boolean square = dress != null ? dress.square
                    : survey.center(t - 1) == survey.center(t) && survey.center(t + 1) == survey.center(t);
            BlockState rail;
            if (square) {
                Block fence = dress != null ? dress.fence(palette) : Blocks.SPRUCE_FENCE;
                Direction back = RoadBlocks.direction(ew, -1), ahead = RoadBlocks.direction(ew, 1);
                rail = fence.defaultBlockState().setValue(prop(back), railAt(survey, c, t - 1)).setValue(prop(ahead),
                        railAt(survey, c, t + 1));
            } else
                rail = Blocks.SPRUCE_SLAB.defaultBlockState();
            if (framed() && bent && square)
                rail = log(wood(palette, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.STRIPPED_SPRUCE_LOG), Direction.Axis.Y);
            terrain.put(c.point(), c.y() + 1, rail, palette);
        }
        int lo = o, hi = o;
        while (survey.deckDepth(t, lo - 1) >= 0)
            lo--;
        while (survey.deckDepth(t, hi + 1) >= 0)
            hi++;
        boolean post = bent && (o == lo || o == hi);
        // Over a village street only the beams under the deck are built, as in 0.3.
        boolean street = terrain.crossesAboveStreet(c.point(), c.ground().y(), c.y());
        if (bent && !street && RoadConfig.NEW_BUILDINGS.get()) {
            // Each deck tile builds one column. Edge tiles also own the leaning posts beyond the deck.
            var bentShape = new Bent(survey, t, lo, hi);
            column(terrain, c, o, bentShape, stairWood, palette);
            if (o == lo)
                for (int x = lo - 1; x >= lo - bentShape.leftLean; x--)
                    column(terrain, c, x, bentShape, stairWood, palette);
            if (o == hi)
                for (int x = hi + 1; x <= hi + bentShape.rightLean; x++)
                    column(terrain, c, x, bentShape, stairWood, palette);
            return;
        }
        int bottom = RoadGame.minY(terrain.level);
        for (int d = 1; c.y() - d > bottom; d++) {
            if (!bent && d > 1 || !bent && !c.edgeTile() || street && d > 1) break;
            var pos = new BlockPos(c.point().x(), c.y() - d, c.point().z());
            var original = terrain.level.getBlockState(pos);
            if (RoadCompat.hasBlockEntity(original)
                    || !(original.isAir() || RoadBlocks.water(original) || original.is(RoadBlocks.ICE)
                            || RoadBlocks.canClear(original))
                    || terrain.protectedAt(c.point(), pos.getY(), pos.getY(), c.route().entersStreet(t),
                            c.streetVerge()))
                break;
            BlockState state = null;
            if (!bent)
                state = RoadBlocks.timber(RoadBlocks.axis(ew));
            else if (post)
                state = RoadBlocks.timber(d > 1 ? Direction.Axis.Y : RoadBlocks.axis(!ew));
            else if ((d - 1) % 4 == 0)
                state = RoadBlocks.timber(RoadBlocks.axis(!ew));
            else if ((d - 2) % 4 == 0 && (o == lo + 1 || o == hi - 1)) {
                // Brace against the nearer post. On a three-block deck the middle brace alternates sides.
                int toward = o == lo + 1 && o == hi - 1 ? (((d - 2) / 4) % 2 == 0 ? -1 : 1) : o == lo + 1 ? -1 : 1;
                state = stair(stairWood, RoadBlocks.direction(!ew, toward), true).setValue(StairBlock.WATERLOGGED,
                        RoadBlocks.water(original));
            }
            if (state != null) terrain.put(c.point(), pos.getY(), state, palette);
        }
    }

    /**
     * Limit the outward lean to the chunk containing each edge tile.
     * Adjacent chunks must agree on the brace endpoints.
     */
    private static final class Bent {
        final int lo, hi, leftLean, rightLean;

        Bent(RouteSurvey survey, int t, int lo, int hi) {
            this.lo = lo;
            this.hi = hi;
            this.leftLean = lean(survey, t, lo, -1);
            this.rightLean = lean(survey, t, hi, 1);
        }

        private static int lean(RouteSurvey survey, int t, int edge, int out) {
            Point at = survey.point(t, edge);
            int k = 0;
            while (k < 2) {
                Point next = survey.point(t, edge + out * (k + 1));
                if (next.x() >> 4 != at.x() >> 4 || next.z() >> 4 != at.z() >> 4) break;
                k++;
            }
            return k;
        }

        int left(int d) { return lo - Math.min(d < 2 ? 0 : (d - 1) / 4, leftLean); }

        int right(int d) { return hi + Math.min(d < 2 ? 0 : (d - 1) / 4, rightLean); }
    }

    private static void column(RoadTerrain terrain, RoadCell c, int x, Bent bent, Block stairWood,
            RoadMaterials palette) {
        var survey = terrain.survey(c.route());
        boolean ew = c.route().eastWest();
        int t = c.row();
        Point p = x == c.offset() ? c.point() : survey.point(t, x);
        if (!terrain.owns(p)) return;
        int bottom = RoadGame.minY(terrain.level);
        for (int d = 1; c.y() - d > bottom; d++) {
            var pos = new BlockPos(p.x(), c.y() - d, p.z());
            var original = terrain.level.getBlockState(pos);
            if (RoadCompat.hasBlockEntity(original)
                    || !(original.isAir() || RoadBlocks.water(original) || original.is(RoadBlocks.ICE)
                            || RoadBlocks.canClear(original))
                    || terrain.protectedAt(p, pos.getY(), pos.getY(), c.route().entersStreet(t), c.streetVerge()))
                break;
            int l = bent.left(d), r = bent.right(d);
            if (x < l || x > r) continue;
            BlockState state = null;
            boolean water = RoadBlocks.water(original);
            if (d == 1)
                state = x >= bent.lo && x <= bent.hi ? RoadBlocks.timber(RoadBlocks.axis(!ew)) : null;
            else if (x == l || x == r)
                state = RoadBlocks.timber(Direction.Axis.Y);
            else if ((d - 1) % 4 == 0)
                state = RoadBlocks.timber(RoadBlocks.axis(!ew));
            else if ((d - 2) % 4 == 0 && (x == l + 1 || x == r - 1)) {
                int toward = x == l + 1 && x == r - 1 ? (((d - 2) / 4) % 2 == 0 ? -1 : 1) : x == l + 1 ? -1 : 1;
                state = stair(stairWood, RoadBlocks.direction(!ew, toward), true).setValue(StairBlock.WATERLOGGED,
                        water);
            } else if (d > 5 && r - l - 1 >= 3) {
                // A tall bent needs a crossing near the middle and a brace just above the next horizontal beam.
                if ((d - 4) % 4 == 0 && (x == l + 1 || x == r - 1))
                    state = stair(stairWood, RoadBlocks.direction(!ew, x == l + 1 ? -1 : 1), false)
                            .setValue(StairBlock.WATERLOGGED, water);
                else if ((d - 3) % 4 == 0 && x > l + 1 && x < r - 1 && Math.abs(2 * x - l - r) <= 1)
                    state = RoadBlocks.timber(RoadBlocks.axis(!ew));
            }
            if (state != null) terrain.put(p, pos.getY(), state, palette);
        }
    }

    private static net.minecraft.world.level.block.state.properties.BooleanProperty prop(Direction d) {
        return switch (d) {
            case NORTH -> FenceBlock.NORTH;
            case SOUTH -> FenceBlock.SOUTH;
            case EAST -> FenceBlock.EAST;
            default -> FenceBlock.WEST;
        };
    }

    private static boolean railAt(RouteSurvey survey, RoadCell c, int t) {
        if (!survey.raised(t) || survey.grade(t) != c.y()) return false;
        int offset = c.offset() + survey.center(c.row()) - survey.center(t);
        int width = survey.built(t) != null && !survey.built(t).timber() ? 5 : c.route().width();
        return survey.deckDepth(t, offset) == 0 && (width >= 4 || offset < 0);
    }

    /** A bottom slab lets water flow over the ford and puts the cart half a block below the surface. */
    void ford(RoadTerrain terrain, RoadCell c) {
        var palette = terrain.materials;
        var ground = c.ground();
        boolean wet = ground.water() && !ground.state().is(RoadBlocks.ICE) && ground.y() == y;
        int mend = blotch(salt + 3, c.row(), c.offset());
        var slab = (mend > 64 ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.COBBLESTONE_SLAB).defaultBlockState()
                .setValue(SlabBlock.TYPE, SlabType.BOTTOM).setValue(SlabBlock.WATERLOGGED, wet);
        terrain.put(c.point(), y, slab, palette);
        for (int d = 1; d <= 4; d++) {
            var pos = new BlockPos(c.point().x(), y - d, c.point().z());
            var old = terrain.level.getBlockState(pos);
            if (RoadCompat.hasBlockEntity(old) || terrain.protectedAt(c.point(), y - d, y - d, false)) break;
            if (old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old)) {
                terrain.put(c.point(), y - d, Blocks.COBBLESTONE.defaultBlockState(), palette);
                continue;
            }
            if (RoadBlocks.naturalGround(old)) {
                boolean firm = RoadApi.solid(terrain.level.getBlockState(pos.below()));
                terrain.put(c.point(), y - d,
                        (firm && blotch(salt + 17, c.row(), c.offset()) < 58 ? Blocks.GRAVEL : Blocks.COBBLESTONE)
                                .defaultBlockState(),
                        palette);
            }
            break;
        }
    }

    private boolean stones(RoadTerrain terrain, Route route) {
        var survey = terrain.survey(route);
        boolean placed = false;
        for (int t : marks) {
            int off = side;
            while (survey.deckDepth(t, off) >= 0)
                off += side;
            Point p = survey.point(t, off);
            int surveyed = terrain.surveyed(p);
            if (!terrain.owns(p) || !Column.wet(surveyed) || Column.top(surveyed) != y
                    || terrain.protectedAt(p, y - 3, y + 1, false))
                continue;
            int r = roll(salt + 23, t, 0, 100);
            Block stone = r < 40 ? Blocks.MOSSY_COBBLESTONE : r < 75 ? Blocks.COBBLESTONE : Blocks.STONE;
            if (!set(terrain, p, y, stone.defaultBlockState(), terrain.materials)) continue;
            placed = true;
            for (int d = 1; d <= 3; d++) {
                var below = terrain.level.getBlockState(new BlockPos(p.x(), y - d, p.z()));
                if (!RoadBlocks.water(below) && !below.isAir()) break;
                terrain.put(p, y - d, Blocks.COBBLESTONE);
            }
        }
        return placed;
    }

    /** Put both markers on the bank opposite the stepping stones, one block clear of the lane. */
    private boolean markers(RoadTerrain terrain, Route route) {
        var survey = terrain.survey(route);
        boolean placed = false;
        Block post = wood(terrain.materials, Blocks.STRIPPED_SPRUCE_LOG, Blocks.STRIPPED_SPRUCE_LOG);
        if (!terrain.materials.supports(post)) return false;
        for (int t : new int[]{left, right}) {
            if (!route.contains(t)) continue;
            int off = -side;
            while (survey.deckDepth(t, off) >= 0)
                off -= side;
            // The same span is visited by distant road chunks. Only an owner may look up
            // structures. Four consecutive candidates can touch at most two adjacent chunks,
            // so each owner can see the full run and agrees on the first suitable column.
            if (!terrain.owns(survey.point(t, off)) && !terrain.owns(survey.point(t, off - 3 * side))) continue;
            Point p = null;
            int top = 0;
            for (int k = 0; k < 4 && p == null; k++, off -= side) {
                Point q = survey.point(t, off);
                int surveyed = terrain.surveyed(q), ground = Column.top(surveyed);
                if (Column.wet(surveyed) || ground < y - 1 || ground > y + 2
                        || terrain.protectedAt(q, ground + 1, ground + 3, false))
                    continue;
                boolean road = false;
                for (Route other : terrain.network.near(new ChunkPos(q.x() >> 4, q.z() >> 4)))
                    if (other.mayReach(q, 8) && terrain.onRoad(other, q, other == route ? 0 : 1)) road = true;
                if (!road) {
                    p = q;
                    top = ground;
                }
            }
            BlockState foot = Blocks.STONE_BRICKS.defaultBlockState();
            if (p == null || !terrain.owns(p) || !set(terrain, p, top + 1, foot, terrain.materials)) continue;
            placed = true;
            set(terrain, p, top + 2, log(post, Direction.Axis.Y), terrain.materials);
            if (terrain.materials.usesLanterns())
                set(terrain, p, top + 3, Blocks.LANTERN.defaultBlockState(), terrain.materials);
        }
        return placed;
    }

    private static final int BOOTH_ROWS = 3, BOOTH_DEPTH = 3, BOOTH_REACH = 5, BOOTH_FOOTING = 3;

    /**
     * Choose a site from the original terrain. A chunk may have built part of the booth by the time its
     * neighbour asks. Check for villages at placement time.
     */
    Booth site(RoadTerrain terrain, Route route) {
        if (sited) return site;
        Booth found = null;
        var survey = terrain.survey(route);
        int gap = terrain.character(route).imperial() ? 3 : 2;
        int firstEnd = roll(salt + 2, 0, 0, 2) == 0 ? -1 : 1;
        search: for (int end : new int[]{firstEnd, -firstEnd})
            for (int shift = 1; shift <= BOOTH_REACH; shift++)
                for (int s : new int[]{side, -side}) {
                    int seat = end < 0 ? left : right;
                    int from = end < 0 ? seat - shift - BOOTH_ROWS + 1 : seat + shift;
                    int mid = from + 1;
                    if (!route.contains(from) || !route.contains(from + BOOTH_ROWS - 1)) continue;
                    // Leave a row between the booth and the overhanging roof.
                    // Otherwise the roof can cut through the booth.
                    if (kind == Kind.COVERED && framed() && from <= coverTo + 3
                            && from + BOOTH_ROWS - 1 >= coverFrom - 3)
                        continue;
                    int across = survey.center(mid) + s * (Math.abs(terrain.finish.laneEdge(route, mid, s)) + gap);
                    int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
                    boolean ok = true;
                    for (int t = from; t < from + BOOTH_ROWS && ok; t++) {
                        if (survey.raised(t) || survey.surveyedWet(t)) {
                            ok = false;
                            break;
                        }
                        int edge = survey.center(t) + terrain.finish.laneEdge(route, t, s);
                        if ((across - edge) * s < gap) {
                            ok = false;
                            break;
                        }
                        for (int b = 0; b < BOOTH_DEPTH && ok; b++) {
                            Point p = route.eastWest() ? new Point(t, across + s * b) : new Point(across + s * b, t);
                            int ground = terrain.surveyed(p);
                            if (Column.wet(ground)) ok = false;
                            high = Math.max(high, Column.top(ground));
                            low = Math.min(low, Column.top(ground));
                            // Query roads around the booth, since chunks on opposite
                            // sides may see different roads near their own centres.
                            for (Route other : terrain.network.near(new ChunkPos(p.x() >> 4, p.z() >> 4)))
                                if (other.mayReach(p, 8) && terrain.onRoad(other, p, other == route ? 0 : 1))
                                    ok = false;
                        }
                    }
                    if (!ok) continue;
                    int grade = survey.grade(mid), floor = Math.min(high, grade + 1);
                    if (floor < grade - 1 || high > floor + 1 || low < floor - BOOTH_FOOTING) continue;
                    if (framed() && !roofRoom(terrain, route, new Booth(from, across, s, floor))) continue;
                    found = new Booth(from, across, s, floor);
                    break search;
                }
        site = found;
        sited = true;
        if (dumping()) {
            String where = found == null ? "none"
                    : boothPoint(route, found, 1, 1).x() + "," + boothPoint(route, found, 1, 1).z() + " floor="
                            + found.floor();
            dump("booth:" + route.route() + ":" + left + ":" + right,
                    "booth route=" + route.route() + " deck=" + left + ".." + right + " at=" + where);
        }
        return found;
    }

    // The framed booth's roof and the sill behind it reach a block past the hut on every side.
    private static int reach() { return framed() ? 1 : 0; }

    private static boolean ownsPart(RoadTerrain terrain, Route route, Booth booth) {
        int r = reach();
        for (int a = -r; a < BOOTH_ROWS + r; a++)
            for (int b = -r; b < BOOTH_DEPTH + r; b++)
                if (terrain.owns(boothPoint(route, booth, a, b))) return true;
        return false;
    }

    // Every chunk that holds part of the booth can see the whole of it, so they all agree.
    private static boolean inVillage(RoadTerrain terrain, Route route, Booth booth) {
        int r = reach();
        for (int a = -r; a < BOOTH_ROWS + r; a++)
            for (int b = -r; b < BOOTH_DEPTH + r; b++)
                if (terrain.protectedAt(boothPoint(route, booth, a, b), booth.floor() - 3, booth.floor() + 7, false))
                    return true;
        return false;
    }

    /**
     * Check the full overhang. The sill needs a clear block behind the floor,
     * and only the roadside eave can overlap the verge.
     */
    private static boolean roofRoom(RoadTerrain terrain, Route route, Booth booth) {
        for (int a = -1; a <= BOOTH_ROWS; a++)
            for (int b = -1; b <= BOOTH_DEPTH; b++) {
                if (a >= 0 && a < BOOTH_ROWS && b >= 0 && b < BOOTH_DEPTH) continue;
                Point p = boothPoint(route, booth, a, b);
                int ground = terrain.surveyed(p);
                if (Column.top(ground) > booth.floor() + (b == BOOTH_DEPTH ? 0 : 2)) return false;
                if (b < 0) continue;
                for (Route other : terrain.network.near(new ChunkPos(p.x() >> 4, p.z() >> 4)))
                    if (other.mayReach(p, 8) && terrain.onRoad(other, p, other == route ? 0 : 1)) return false;
            }
        return true;
    }

    private static Point boothPoint(Route route, Booth booth, int a, int b) {
        int t = booth.from() + a, c = booth.across() + booth.side() * b;
        return route.eastWest() ? new Point(t, c) : new Point(c, t);
    }

    /** Keep logs out of the original booth. A neighbouring chunk can still fell a tree connected to it. */
    private boolean buildBooth(RoadTerrain terrain, Route route, Booth booth, RoadMaterials palette) {
        if (framed()) return buildFramedBooth(terrain, route, booth, palette);
        boolean ew = route.eastWest(), placed = false;
        int f = booth.floor(), s = booth.side();
        var board = planks(palette).defaultBlockState();
        for (int a = 0; a < BOOTH_ROWS; a++)
            for (int b = 0; b < BOOTH_DEPTH; b++) {
                Point p = boothPoint(route, booth, a, b);
                if (!terrain.owns(p)) continue;
                placed = true;
                for (int h = 1; h <= 5; h++) {
                    var pos = new BlockPos(p.x(), f + h, p.z());
                    var old = terrain.level.getBlockState(pos);
                    if (Trees.woody(old))
                        Trees.fell(terrain, pos);
                    else if (!old.isAir() && !RoadCompat.hasBlockEntity(old)
                            && (RoadBlocks.canClear(old) || RoadBlocks.naturalGround(old)))
                        terrain.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                }
                terrain.put(p, f, board, palette);
                for (int d = 1; d <= BOOTH_FOOTING; d++) {
                    var below = terrain.level.getBlockState(new BlockPos(p.x(), f - d, p.z()));
                    if (RoadCompat.hasBlockEntity(below) || RoadApi.solid(below) && below.getFluidState().isEmpty())
                        break;
                    terrain.put(p, f - d, Blocks.COBBLESTONE.defaultBlockState(), palette);
                }
                boolean corner = (a == 0 || a == BOOTH_ROWS - 1) && (b == 0 || b == BOOTH_DEPTH - 1);
                boolean door = b == 0 && a == 1, inside = a == 1 && b == 1;
                for (int h = 1; h <= 3; h++) {
                    BlockState state = null;
                    if (corner)
                        state = board;
                    else if (door)
                        state = h == 3 ? board : null;
                    else if (!inside) {
                        boolean window = h == 2
                                && (b == BOOTH_DEPTH - 1 || a == (roll(salt + 19, 0, 0, 2) == 0 ? 0 : BOOTH_ROWS - 1));
                        state = window
                                ? fence(palette).defaultBlockState()
                                        .setValue(prop(RoadBlocks.direction(ew, -1)), b == BOOTH_DEPTH - 1)
                                        .setValue(prop(RoadBlocks.direction(ew, 1)), b == BOOTH_DEPTH - 1)
                                        .setValue(prop(RoadBlocks.direction(!ew, -1)), b != BOOTH_DEPTH - 1)
                                        .setValue(prop(RoadBlocks.direction(!ew, 1)), b != BOOTH_DEPTH - 1)
                                : board;
                    }
                    if (state != null) terrain.put(p, f + h, state, palette);
                }
                BlockState roof;
                if (b == 1) {
                    terrain.put(p, f + 4, board, palette);
                    roof = slab(palette).defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
                    terrain.put(p, f + 5, roof, palette);
                } else {
                    int up = b == 0 ? s : -s;
                    terrain.put(p, f + 4, stair(stairs(palette), RoadBlocks.direction(!ew, up), false), palette);
                }
                if (inside && terrain.materials.usesLanterns())
                    terrain.put(p, f + 3,
                            Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true), palette);
            }
        return placed;
    }

    /** The framed booth has a beam across the doorway under the canopy. */
    private boolean buildFramedBooth(RoadTerrain terrain, Route route, Booth booth, RoadMaterials palette) {
        boolean ew = route.eastWest(), placed = false;
        int f = booth.floor(), s = booth.side();
        BlockState board = planks(palette).defaultBlockState(), siding = siding(palette).defaultBlockState();
        var plinth = (palette.supports(Blocks.STONE_BRICKS) ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE)
                .defaultBlockState();
        var along = RoadBlocks.axis(ew);
        Direction out = RoadBlocks.direction(!ew, s), in = out.getOpposite();
        BlockState window = palette.supports(Blocks.GLASS_PANE) ? Blocks.GLASS_PANE.defaultBlockState()
                .setValue(prop(RoadBlocks.direction(ew, -1)), true).setValue(prop(RoadBlocks.direction(ew, 1)), true)
                : null;
        boolean lanterns = terrain.materials.usesLanterns();
        Block chain = BlockIds.first("minecraft:iron_chain", "minecraft:chain");
        int gable = roll(salt + 19, 0, 0, 2) == 0 ? 0 : BOOTH_ROWS - 1;
        for (int a = -1; a <= BOOTH_ROWS; a++)
            for (int b = -1; b <= BOOTH_DEPTH; b++) {
                Point p = boothPoint(route, booth, a, b);
                if (!terrain.owns(p)) continue;
                boolean body = a >= 0 && a < BOOTH_ROWS && b >= 0 && b < BOOTH_DEPTH;
                if (body) {
                    placed = true;
                    for (int h = 1; h <= 6; h++) {
                        var pos = new BlockPos(p.x(), f + h, p.z());
                        var old = terrain.level.getBlockState(pos);
                        if (Trees.woody(old))
                            Trees.fell(terrain, pos);
                        else if (!old.isAir() && !RoadCompat.hasBlockEntity(old)
                                && (RoadBlocks.canClear(old) || RoadBlocks.naturalGround(old)))
                            terrain.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                    terrain.put(p, f, board, palette);
                    for (int d = 1; d <= BOOTH_FOOTING; d++) {
                        var below = terrain.level.getBlockState(new BlockPos(p.x(), f - d, p.z()));
                        if (RoadCompat.hasBlockEntity(below) || RoadApi.solid(below) && below.getFluidState().isEmpty())
                            break;
                        terrain.put(p, f - d, Blocks.COBBLESTONE.defaultBlockState(), palette);
                    }
                    boolean corner = (a == 0 || a == BOOTH_ROWS - 1) && (b == 0 || b == BOOTH_DEPTH - 1);
                    boolean door = b == 0 && a == 1, inside = a == 1 && b == 1;
                    if (inside) {
                        if (lanterns && chain != null) {
                            terrain.put(p, f + 4, chain.defaultBlockState(), palette);
                            terrain.put(p, f + 3, HANGING_LANTERN, palette);
                        }
                    } else if (corner) {
                        terrain.put(p, f + 1, plinth, palette);
                        for (int h = 2; h <= 4; h++)
                            terrain.put(p, f + h, log(frameLog(palette), Direction.Axis.Y), palette);
                    } else {
                        if (!door) terrain.put(p, f + 1, plinth, palette);
                        boolean glazed = b == BOOTH_DEPTH - 1 || a == gable && b == 1;
                        if (!door)
                            for (int h = 2; h <= 3; h++) {
                                BlockState state = siding;
                                if (h == 2 && glazed) state = window != null && b == BOOTH_DEPTH - 1 ? window
                                        : fence(palette).defaultBlockState()
                                                .setValue(prop(RoadBlocks.direction(ew, -1)), b == BOOTH_DEPTH - 1)
                                                .setValue(prop(RoadBlocks.direction(ew, 1)), b == BOOTH_DEPTH - 1)
                                                .setValue(prop(RoadBlocks.direction(!ew, -1)), b != BOOTH_DEPTH - 1)
                                                .setValue(prop(RoadBlocks.direction(!ew, 1)), b != BOOTH_DEPTH - 1);
                                terrain.put(p, f + h, state, palette);
                            }
                        if (door) terrain.put(p, f + 3, log(frameLog(palette), along), palette);
                        terrain.put(p, f + 4, log(frameLog(palette), b == 1 ? RoadBlocks.axis(!ew) : along), palette);
                    }
                }
                if (b == -1 || b == BOOTH_DEPTH) {
                    Direction toWall = b < 0 ? out : in;
                    set(terrain, p, f + 4,
                            b < 0 && a == 1 ? log(frameLog(palette), along) : slabOf(frameSlab(palette), SlabType.TOP),
                            palette);
                    if (a == 0 || a == BOOTH_ROWS - 1)
                        set(terrain, p, f + 3, stair(frameStairs(palette), toWall, true), palette);
                    if (b < 0 && a == 1 && lanterns) set(terrain, p, f + 3, HANGING_LANTERN, palette);
                } else if (b == 1) {
                    if (!body) set(terrain, p, f + 4, log(frameLog(palette), along), palette);
                    set(terrain, p, f + 5, framePlanks(palette).defaultBlockState(), palette);
                    set(terrain, p, f + 6, slabOf(frameSlab(palette), SlabType.BOTTOM), palette);
                } else {
                    Block tile = body ? wood(palette, sidingWood().stairs(), Blocks.SPRUCE_STAIRS)
                            : frameStairs(palette);
                    set(terrain, p, f + 5, stair(tile, b == 0 ? out : in, false), palette);
                }
                if (b == BOOTH_DEPTH && a == 1) {
                    set(terrain, p, f + 1, stair(frameStairs(palette), in, true), palette);
                    if (lanterns) set(terrain, p, f + 2, Blocks.POTTED_POPPY.defaultBlockState(), palette);
                }
                if (b == BOOTH_DEPTH && (a == 0 || a == BOOTH_ROWS - 1)) {
                    Block shutter = frameDetail(palette, Blocks.SPRUCE_TRAPDOOR, Blocks.DARK_OAK_TRAPDOOR);
                    if (shutter != null)
                        set(terrain, p, f + 2, shutter.defaultBlockState().setValue(TrapDoorBlock.FACING, out)
                                .setValue(TrapDoorBlock.OPEN, true), palette);
                }
            }
        return placed;
    }

    /** Place the parts that can fall outside the chunk containing the deck. */
    boolean fittings(RoadTerrain terrain, Route route, List<Route> routes, RoadMaterials palette) {
        boolean placed = look != null && look.fittings(terrain, route, palette);
        if (kind == Kind.COVERED)
            placed |= framed() ? framedFittings(terrain, route, palette) : eaves(terrain, route, palette);
        if (kind == Kind.FORD) placed |= stones(terrain, route);
        if (kind == Kind.FORD && framed()) placed |= markers(terrain, route);
        if (booth) {
            var at = site(terrain, route);
            if (at != null && ownsPart(terrain, route, at) && !inVillage(terrain, route, at))
                placed |= buildBooth(terrain, route, at, palette);
        }
        return placed;
    }

    private static final String DUMP = System.getProperty("fourwinds.dumpBridges");
    private static final Set<String> DUMPED = ConcurrentHashMap.newKeySet();

    public static boolean dumping() { return DUMP != null; }

    /** -Dfourwinds.dumpBridges=file appends one line per crossing fitted, once each. */
    public static void dump(String key, String line) {
        if (DUMP == null || !DUMPED.add(key)) return;
        synchronized (DUMPED) {
            try {
                Files.writeString(Path.of(DUMP), line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                RoadLog.failed("Writing the bridge dump", e);
            }
        }
    }
}
