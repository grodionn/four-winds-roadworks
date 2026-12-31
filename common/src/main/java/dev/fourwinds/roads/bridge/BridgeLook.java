package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RegionCharacter;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadPaving;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.RoadsideDecor;
import dev.fourwinds.roads.roadside.RoadsideFlora;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Deck profile and palette shared by every chunk of a crossing. {@link BridgeSurvey} chooses the profile before
 * any blocks are placed.
 */
public final class BridgeLook {
    enum Type { HUMP, STONE_HUMP, HANGING, BEAM, ARCH, VIADUCT }

    /** The palette may omit trapdoors and buttons. */
    public record Timber(Block log, Block planks, Block slab, Block darkSlab, Block midSlab, Block stairs, Block darkStairs,
            Block fence, Block dark, Block post, BlockState trap, BlockState button) {
        public static Timber of(RoadStyle style, RegionCharacter.Wood area, RoadMaterials palette) {
            String own = area == null ? "spruce" : area.name().toLowerCase(java.util.Locale.ROOT);
            String main, dark;
            switch (style) {
                case SAVANNA -> {
                    main = "acacia";
                    dark = "spruce";
                }
                case JUNGLE -> {
                    main = "jungle";
                    dark = "spruce";
                }
                case CHERRY -> {
                    main = "cherry";
                    dark = "dark_oak";
                }
                case DEEP_FOREST -> {
                    main = "spruce";
                    dark = "dark_oak";
                }
                case WETLAND -> {
                    main = "mangrove";
                    dark = "dark_oak";
                }
                case SNOWY, DESERT -> {
                    main = "spruce";
                    dark = "dark_oak";
                }
                case BADLANDS -> {
                    main = "dark_oak";
                    dark = "spruce";
                }
                default -> {
                    main = own;
                    dark = own.equals("dark_oak") ? "spruce" : own.equals("spruce") ? "dark_oak" : "spruce";
                }
            }
            var trap = BlockBits.of(dark + "_trapdoor[open=true,half=bottom]");
            var button = BlockBits.of("stone_button[face=wall]");
            return new Timber(pick(palette, "stripped_" + main + "_log", Blocks.STRIPPED_SPRUCE_LOG),
                    pick(palette, main + "_planks", Blocks.SPRUCE_PLANKS),
                    pick(palette, main + "_slab", Blocks.SPRUCE_SLAB),
                    pick(palette, dark + "_slab", Blocks.SPRUCE_SLAB),
                    pick(palette, (main.equals("oak") || dark.equals("oak") ? "birch" : "oak") + "_slab",
                            Blocks.SPRUCE_SLAB),
                    pick(palette, main + "_stairs", Blocks.SPRUCE_STAIRS),
                    pick(palette, dark + "_stairs", Blocks.SPRUCE_STAIRS),
                    pick(palette, dark + "_fence", Blocks.SPRUCE_FENCE),
                    pick(palette, dark + "_planks", Blocks.SPRUCE_PLANKS),
                    pick(palette, dark + "_log", Blocks.SPRUCE_LOG),
                    palette.usesLanterns() ? trap : null, palette.usesLanterns() ? button : null);
        }

        private static Block pick(RoadMaterials palette, String id, Block fallback) {
            var block = BlockIds.block("minecraft:" + id);
            return block != null && palette.supports(block) ? block : fallback;
        }
    }

    private static final int POST = 6;
    private static final int TOWER = 6, FOOT = 9;
    private static final int STRIDE = 4, WING = 4;

    final Type type;
    final int left, right, base, water;
    final boolean square;
    final RoadStyle style;
    private final RegionCharacter.Wood wood;
    private final long salt;
    /** The walking surface of each row over that of a full block at {@link #base}, in half blocks. */
    private final int[] half;

    final int pitch;

    private BridgeLook(Type type, int left, int right, int base, int water, boolean square, RoadStyle style,
            RegionCharacter.Wood wood, long salt, int[] half) {
        this(type, left, right, base, water, square, style, wood, salt, half, 11);
    }

    private BridgeLook(Type type, int left, int right, int base, int water, boolean square, RoadStyle style,
            RegionCharacter.Wood wood, long salt, int[] half, int pitch) {
        this.pitch = pitch;
        this.type = type;
        this.left = left;
        this.right = right;
        this.base = base;
        this.water = water;
        this.square = square;
        this.style = style;
        this.wood = wood;
        this.salt = salt;
        this.half = half;
    }

    public static boolean on() { return RoadConfig.NEW_LOOKS.get() && RoadConfig.styles(); }

    static BridgeLook level(Type type, int left, int right, int y, int water, boolean square, RoadStyle style,
            RegionCharacter.Wood wood, long salt) {
        return new BridgeLook(type, left, right, y, water, square, style, wood, salt, new int[right - left + 1]);
    }

    static BridgeLook hump(boolean stone, int left, int right, int bank, int water, RoadStyle style,
            RegionCharacter.Wood wood, long salt) {
        int n = right - left + 1, crown = Math.min(4, Math.max(0, (n - 3) / 2));
        var half = new int[n];
        for (int i = 0; i < n; i++)
            half[i] = Math.min(crown, Math.min(i, n - 1 - i));
        return new BridgeLook(stone ? Type.STONE_HUMP : Type.HUMP, left, right, bank, water, true, style, wood, salt,
                half);
    }

    /** The sag is measured in half blocks below the ends. */
    static BridgeLook hanging(int left, int right, int y, int water, int sag, RoadStyle style,
            RegionCharacter.Wood wood, long salt) {
        int n = right - left + 1;
        var half = new int[n];
        for (int i = 0; i < n; i++) {
            double u = i / (double) (n - 1);
            // The parabola is zero at both towers and one at the midpoint.
            // Negative values put the deck below the towers.
            half[i] = -(int) Math.round(sag * 4 * u * (1 - u));
        }
        return new BridgeLook(Type.HANGING, left, right, y, water, true, style, wood, salt, half);
    }

    static BridgeLook viaduct(int left, int right, int from, int[] half, int pitch, int water, boolean square,
            RoadStyle style, RegionCharacter.Wood wood, long salt) {
        return new BridgeLook(Type.VIADUCT, left, right, from, water, square, style, wood, salt, half, pitch);
    }

    /** Keep the original profile if there's too little room to reach both banks. */
    BridgeLook meeting(int leftY, int rightY) {
        var met = BridgeBay.meeting(half, 2 * (leftY - base), 2 * (rightY - base));
        return met == null ? this
                : new BridgeLook(type, left, right, base, water, square, style, wood, salt, met, pitch);
    }

    boolean stone() { return type == Type.ARCH || type == Type.STONE_HUMP || type == Type.VIADUCT; }

    /** Leave the bays open under a low deck so the piers never dam the stream. */
    boolean low() {
        return type == Type.STONE_HUMP || type == Type.ARCH && base - water <= 5;
    }

    static int shoulder(BridgeBay bay, int t) { return Math.max(0, 3 - Math.min(t - bay.left(), bay.right() - t)); }

    private int at(int t) { return half[clamp(t, left, right) - left]; }

    // A sagging deck has negative offsets. A half step below the base still occupies the base block.
    int level(int t) { return base + Math.floorDiv(at(t) + 1, 2); }

    boolean slab(int t) { return Math.floorMod(at(t), 2) == 1; }

    /** Include both ends and spread the posts evenly so the last gap isn't shorter. */
    static boolean post(int t, int left, int right) {
        int n = right - left;
        if (t < left || t > right) return false;
        if (n < 4) return t == left || t == right;
        int bays = Math.max(2, (n + POST - 1) / POST);
        for (int i = 0; i <= bays; i++)
            if (t == left + (n * i + bays / 2) / bays) return true;
        return false;
    }

    static boolean lit(RoadTerrain terrain, Point p) {
        return terrain.materials.usesLanterns() && RoadConfig.ROAD_LIGHTS.near(p.x(), p.z(), 8)
                && RoadConfig.LIGHTS_AT_BRIDGES.near(p.x(), p.z(), 8);
    }

    /** First column outside the lane, including any extra width on a diagonal. */
    static int outside(RouteSurvey survey, int t, int side) {
        int o = edge(survey.route.width(), side);
        while (Math.abs(o) < 6 && survey.deckDepth(t, o) >= 0)
            o += side;
        return o;
    }

    private static Direction outward(Route route, int side) { return RoadBlocks.direction(!route.eastWest(), side); }

    private static boolean set(RoadTerrain terrain, Point p, int y, BlockState state, RoadMaterials palette) {
        return state != null && terrain.owns(p) && BridgeDress.set(terrain, p, y, state, palette);
    }

    private static boolean set(RoadTerrain terrain, Point p, int y, Block block, RoadMaterials palette) {
        return set(terrain, p, y, block.defaultBlockState(), palette);
    }

    private static BlockState upright(Block log) { return BlockBits.axis(log.defaultBlockState(), Direction.Axis.Y); }

    private static void leg(RoadTerrain terrain, Point p, int y, int water, int depth, Block log,
            RoadMaterials palette) {
        int foot = y;
        var pos = new BlockPos.MutableBlockPos();
        while (y - foot < depth && terrain.reachable(pos.set(p.x(), foot, p.z()))) {
            var old = terrain.level.getBlockState(pos);
            if (!(old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old))) break;
            foot--;
        }
        for (int h = y; h > foot; h--) {
            boolean stone = h <= water + 1 || h <= foot + 2;
            if (!set(
                    terrain, p, h, stone
                            ? (blotch(p.x() * 31L + p.z(), h, 0) < 45 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE)
                                    .defaultBlockState()
                            : upright(log),
                    palette))
                break;
        }
        if (!terrain.materials.usesLanterns()) return;
        for (int i = 0; i < 4; i++) {
            var away = Direction.from2DDataValue(i);
            Point q = new Point(p.x() + away.getStepX(), p.z() + away.getStepZ());
            if (!terrain.owns(q)) continue;
            int from = Column.wet(terrain.surveyed(q)) ? Math.min(y - 1, water) : y - 3,
                    bed = PierFeet.bed(terrain, q, from);
            if (y - bed < 4) continue;
            PierFeet.column(terrain, q, bed, bed + (y - bed >= 7 ? 2 : 1), away.getOpposite(),
                    h -> Blocks.MOSSY_COBBLESTONE.defaultBlockState(),
                    h -> (h % 2 == 0 ? Blocks.MOSSY_COBBLESTONE_STAIRS : Blocks.COBBLESTONE_STAIRS)
                            .defaultBlockState());
        }
    }

    private static void face(RoadTerrain terrain, Point out, Direction outward, int shutter, int stud, Timber wood,
            RoadMaterials palette) {
        if (wood.trap() != null && shutter != Integer.MIN_VALUE)
            set(terrain, out, shutter, BlockBits.facing(wood.trap(), outward), palette);
        if (wood.button() != null && stud != Integer.MIN_VALUE)
            set(terrain, out, stud, BlockBits.facing(wood.button(), outward), palette);
    }

    void deck(RoadTerrain terrain, RoadCell c, RoadMaterials palette) {
        var wood = Timber.of(style, this.wood, palette);
        int t = c.row(), y = c.y();
        boolean dark = type != Type.HUMP && roll(salt + 3, t, 0, 100) < 24;
        if (type == Type.HANGING) {
            int d = toPost(t);
            var board = (d == 0 || t == left || t == right ? wood.darkSlab() : d >= 2 ? wood.midSlab() : wood.slab())
                    .defaultBlockState();
            terrain.put(c.point(), y, slab(t) ? board : BlockBits.with(board, "type", "top"), palette);
            // Alternate full joists with thinner boards.
            if (d != 0 && t > left + 1 && t < right - 1 && Math.floorMod(t - left, 2) == 1) {
                if (!slab(t))
                    terrain.put(c.point(), y, BlockBits.with(board, "type", "double"), palette);
                else if (y - 1 > water) BridgeDress.set(terrain, c.point(), y - 1,
                        BlockBits.with(wood.darkSlab().defaultBlockState(), "type", "top"), palette);
            }
            if (d == 0 && y - 1 > water) BridgeDress.set(terrain, c.point(), y - 1,
                    y - 2 > water
                            ? BlockBits.axis(wood.log().defaultBlockState(), RoadBlocks.axis(!c.route().eastWest()))
                            : BlockBits.with(wood.darkSlab().defaultBlockState(), "type", "top"),
                    palette);
            return;
        }
        terrain.put(c.point(), y,
                slab(t) ? wood.slab().defaultBlockState() : (dark ? wood.dark() : wood.planks()).defaultBlockState(),
                palette);
        if (c.ground().water() || Math.min(t - left, right - t) > 3 || y - c.ground().y() > 3)
            carry(terrain, c, post(t, left, right), water, wood, palette);
        else
            for (int h = y - 1; h > c.ground().y(); h--)
                if (!BridgeDress.set(terrain, c.point(), h, Blocks.COARSE_DIRT.defaultBlockState(), palette)) break;
    }

    private static void carry(RoadTerrain terrain, RoadCell c, boolean post, int water, Timber wood,
            RoadMaterials palette) {
        boolean ew = c.route().eastWest();
        int y = c.y();
        if (y - 1 <= water) return;
        var log = wood.log().defaultBlockState();
        // With a single row of air over the water, logs would close it like a wall: only half blocks go there.
        boolean low = y - 2 <= water;
        BlockState joist = BlockBits.with(wood.darkSlab().defaultBlockState(), "type", "top");
        BlockState state = low ? post || c.edgeTile() || (c.row() & 1) == 0 ? joist : null
                : post ? BlockBits.axis(log, RoadBlocks.axis(!ew))
                        : c.edgeTile() ? BlockBits.axis(log, RoadBlocks.axis(ew)) : (c.row() & 1) == 0 ? joist : null;
        if (state == null || !BridgeDress.set(terrain, c.point(), y - 1, state, palette)) return;
        if (!post || !c.edgeTile() || c.width() < 3 || y - 2 <= water) return;
        int side = terrain.survey(c.route()).deckDepth(c.row(), c.offset() + 1) < 0 ? 1 : -1;
        BridgeDress.set(terrain, c.point(), y - 2, BlockBits.with(
                BlockBits.facing(wood.stairs().defaultBlockState(), outward(c.route(), side)), "half", "top"), palette);
    }

    /** Returns the timber span containing this row, or null on solid ground. */
    private static int[] gullyEnds(RoadTerrain terrain, Route route, int t) {
        var survey = terrain.survey(route);
        if (survey.built(t) != null) return null;
        if (survey.viaduct(t) != null) {
            int l = t, r = t;
            while (t - l < 48 && trestle(survey, l - 1))
                l--;
            while (r - t < 48 && trestle(survey, r + 1))
                r++;
            return new int[]{l, r};
        }
        var bay = terrain.ravine(route, t);
        return bay == null ? null : new int[]{bay.left() + 1, bay.right() - 1};
    }

    static void gully(RoadTerrain terrain, RoadCell c) {
        var look = terrain.character(c.route());
        var palette = terrain.materials;
        var wood = Timber.of(quiet(look.style(c.row())), look.region(c.row()).timber(), palette);
        long salt = terrain.level.getSeed() ^ c.route().route() * 0x9e3779b97f4a7c15L;
        var deck = c.rise() != 0 ? RoadPaving.floorState(c, wood.stairs())
                : (roll(salt + 3, c.row(), 0, 100) < 24 ? wood.dark() : wood.planks()).defaultBlockState();
        terrain.put(c.point(), c.y(), deck, palette);
        var ends = gullyEnds(terrain, c.route(), c.row());
        if (!terrain.crossesAboveStreet(c.point(), c.ground().y(), c.y()))
            carry(terrain, c, ends != null && ends[1] - ends[0] >= 3 && post(c.row(), ends[0], ends[1]),
                    c.ground().water() ? c.ground().y() : Integer.MIN_VALUE / 2, wood, palette);
    }

    boolean fittings(RoadTerrain terrain, Route route, RoadMaterials palette) {
        var survey = terrain.survey(route);
        var chunk = RoadCompat.center(terrain.level);
        int lo = route.eastWest() ? chunk.getMinBlockX() : chunk.getMinBlockZ();
        var wood = stone() ? null : Timber.of(style, this.wood, palette);
        for (int t = Math.max(left, lo - 1); t <= Math.min(right, lo + 16); t++)
            for (int side = -1; side <= 1; side += 2) {
                var span = stone() ? survey.span(t) : null;
                int o = span != null && span.diagonalStone() != null ? span.diagonalStone().edge(t, side) + side
                        : outside(survey, t, side);
                Point p = survey.point(t, o), out = survey.point(t, o + side);
                if (crossed(terrain, route, p)) continue;
                switch (type) {
                    case HUMP -> hump(terrain, route, t, side, p, out, wood, palette);
                    case HANGING -> hanging(terrain, route, survey, t, side, p, out, wood, palette);
                    case BEAM -> beam(terrain, route, survey, t, side, o, p, out, wood, palette);
                    default -> {
                        if (span != null && span.bay() != null && StoneBridge.on(palette))
                            StoneBridge.fittings(terrain, survey, this, span.bay(), t, side, o);
                        ivy(terrain, survey, t, side, o, p);
                    }
                }
            }
        if (terrain.materials.usesLanterns()) {
            greenery(terrain, route, survey, left, -1);
            greenery(terrain, route, survey, right, 1);
        }
        return true;
    }

    /** Another road's carriageway runs here, so the rail opens for it. */
    static boolean crossed(RoadTerrain terrain, Route own, Point p) {
        for (Route route : terrain.network.near(RoadCompat.center(terrain.level)))
            if (route != own && route.mayReach(p, 2) && terrain.onRoad(route, p, 0)) return true;
        return false;
    }

    private void hump(RoadTerrain terrain, Route route, int t, int side, Point p, Point out, Timber wood,
            RoadMaterials palette) {
        int y = level(t);
        boolean end = t == left || t == right;
        var outward = outward(route, side);
        if (!post(t, left, right)) {
            set(terrain, p, y, wood.dark(), palette);
            set(terrain, p, y + 1, slab(t) ? wood.slab() : wood.planks(), palette);
            return;
        }
        int top = end ? y + 2 : y + 1 + (slab(t) ? 1 : 0);
        for (int h = y; h <= top; h++)
            set(terrain, p, h, upright(wood.log()), palette);
        leg(terrain, p, y - 1, water, FOOT, wood.log(), palette);
        if (lit(terrain, p))
            set(terrain, p, top + 1, Blocks.LANTERN, palette);
        else
            set(terrain, p, top + 1, wood.slab(), palette);
        face(terrain, out, outward, y + 1, end ? y + 2 : y, wood, palette);
    }

    /** Measure from the nearer end so the lantern rows mirror each other. */
    private int toPost(int t) {
        int from = left + 1, n = right - left - 2, bays = Math.max(2, Math.round(n / (float) STRIDE)),
                best = Integer.MAX_VALUE;
        for (int i = 1; i < bays; i++) {
            int at = 2 * i <= bays ? from + (n * i + bays / 2) / bays : from + n - (n * (bays - i) + bays / 2) / bays;
            best = Math.min(best, Math.abs(t - at));
        }
        return best;
    }

    private void hanging(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side, Point p, Point out,
            Timber wood, RoadMaterials palette) {
        int y = level(t), d = toPost(t);
        if (t <= left + 1 || t >= right - 1) {
            gate(terrain, route, survey, t, side, wood, palette);
            return;
        }
        var across = BlockBits.axis(wood.log().defaultBlockState(), RoadBlocks.axis(!route.eastWest()));
        if (d == 0) {
            set(terrain, p, y, wood.dark(), palette);
            if (y - 1 > water) {
                set(terrain, p, y - 1, across, palette);
                set(terrain, out, y - 1, across, palette);
            }
            set(terrain, p, y + 1, wood.fence(), palette);
            if (lit(terrain, p)) set(terrain, p, y + 2, Blocks.LANTERN, palette);
            return;
        }
        // Keep the rail short and level on either side of each post.
        int step = toPost(t - 1) == 0 ? -1 : toPost(t + 1) == 0 ? 1 : 0;
        boolean rail = step != 0 && level(t + step) == y;
        if (slab(t) && !rail) {
            set(terrain, p, y, wood.darkSlab(), palette);
            if (y - 1 > water)
                set(terrain, p, y - 1, BlockBits.with(wood.darkSlab().defaultBlockState(), "type", "top"), palette);
        } else
            set(terrain, p, y, wood.dark(), palette);
        if (rail) set(terrain, p, y + 1, BlockBits.with(wood.fence().defaultBlockState(),
                RoadBlocks.direction(route.eastWest(), step).getSerializedName(), "true"), palette);
    }

    private void gate(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side, Timber wood,
            RoadMaterials palette) {
        boolean first = t <= left + 1;
        int y = base, end = first ? left : right;
        // Use the outer row's offset for both rows so the gate stays square.
        int o = outside(survey, end, side);
        var outward = outward(route, side);
        var away = RoadBlocks.direction(route.eastWest(), first ? -1 : 1);
        Point p = survey.point(t, o), out = survey.point(t, o + side);
        boolean outer = t == end;
        set(terrain, p, y, Blocks.MOSSY_COBBLESTONE, palette);
        stoneFoot(terrain, p, y - 1, palette);
        set(terrain, p, y + 1, outer ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS, palette);
        var step = palette.usesLanterns() ? BlockBits.of(outer ? "mossy_cobblestone_stairs" : "cobblestone_stairs")
                : null;
        if (set(terrain, out, y, outer ? Blocks.COBBLESTONE : Blocks.MOSSY_COBBLESTONE, palette)) {
            stoneFoot(terrain, out, y - 1, palette);
            if (step != null) set(terrain, out, y + 1, BlockBits.facing(step, outward.getOpposite()), palette);
        }
        if (outer && step != null) {
            Point before = survey.point(end + (first ? -1 : 1), o);
            if (terrain.owns(before) && !terrain.onRoad(route, before, 0)
                    && set(terrain, before, y + 1, BlockBits.facing(step, away.getOpposite()), palette))
                stoneFoot(terrain, before, y, palette);
        }
        for (int h = 2; h <= TOWER; h++)
            set(terrain, p, y + h, h == 3 || h == TOWER ? upright(wood.log()) : upright(wood.post()), palette);
        // Shorten the lower roof tiers where they meet the bank.
        int reach = WING;
        for (int k = 1; k <= WING; k++)
            for (int row = 0; row < 2; row++) {
                Point q = survey.point(end + (first ? row : -row), o + side * k);
                if (Column.top(terrain.surveyed(q)) >= y + 3) reach = Math.min(reach, k - 1);
            }
        var tip = BlockBits.with(BlockBits.facing(wood.darkStairs().defaultBlockState(), outward.getOpposite()), "half",
                "top");
        for (int k = 1; k <= reach; k++) {
            Point q = survey.point(t, o + side * k);
            set(terrain, q, y + TOWER - 1,
                    k == reach ? tip : BlockBits.with(wood.darkSlab().defaultBlockState(), "type", "top"), palette);
            if (k == reach) set(terrain, q, y + TOWER, wood.darkSlab(), palette);
            if (k < reach)
                set(terrain, q, y + TOWER, k == 1 ? upright(wood.log()) : wood.slab().defaultBlockState(), palette);
            if (k < reach - 1) set(terrain, q, y + TOWER + 1, wood.darkSlab(), palette);
        }
        if (reach >= 2 && outer && lit(terrain, p))
            set(terrain, survey.point(t, o + side * (reach - 1)), y + TOWER - 2, RoadCompat.hangingLantern(), palette);
        else if (reach >= 1) set(terrain, out, y + TOWER - 2, BlockBits.with(
                BlockBits.facing(wood.stairs().defaultBlockState(), outward.getOpposite()), "half", "top"), palette);
        set(terrain, p, y + TOWER + 1, wood.dark(), palette);
        set(terrain, p, y + TOWER + 2, wood.darkSlab(), palette);
        var brace = BlockBits.with(BlockBits.facing(wood.darkStairs().defaultBlockState(), outward), "half", "top");
        var beam = BlockBits.axis(wood.log().defaultBlockState(), RoadBlocks.axis(!route.eastWest()));
        for (int k = o - side; side < 0 ? k <= 0 : k >= 0; k -= side) {
            Point q = survey.point(t, k);
            boolean corner = k == o - side;
            set(terrain, q, y + TOWER, corner ? brace : beam, palette);
            set(terrain, q, y + TOWER + 1,
                    corner ? BlockBits.facing(wood.darkStairs().defaultBlockState(), outward.getOpposite())
                            : wood.dark().defaultBlockState(),
                    palette);
            if (!corner) set(terrain, q, y + TOWER + 2, wood.darkSlab(), palette);
            if (k == 0 && outer && lit(terrain, q))
                set(terrain, q, y + TOWER - 1, RoadCompat.hangingLantern(), palette);
        }
    }

    private static void stoneFoot(RoadTerrain terrain, Point p, int y, RoadMaterials palette) {
        for (int h = y; h > y - FOOT; h--)
            if (!set(terrain, p, h,
                    roll(p.x() * 31L + p.z(), h, 7, 100) < 40 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE, palette))
                return;
    }

    private void beam(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side, int o, Point p, Point out,
            Timber wood, RoadMaterials palette) {
        rail(terrain, route, survey, t, side, p, out, level(t), post(t, left, right), true, left, right, true, water,
                wood, palette);
    }

    private static void rail(RoadTerrain terrain, Route route, RouteSurvey survey, int t, int side, Point p, Point out,
            int y, boolean post, boolean light,
            int from, int to, boolean legs, int water, Timber wood, RoadMaterials palette) {
        set(terrain, p, y, BlockBits.axis(wood.log().defaultBlockState(), RoadBlocks.axis(route.eastWest())), palette);
        if (post) {
            set(terrain, p, y + 1, upright(wood.log()), palette);
            if (light && lit(terrain, p))
                set(terrain, p, y + 2, Blocks.LANTERN, palette);
            else
                set(terrain, p, y + 2, wood.slab(), palette);
            face(terrain, out, outward(route, side), y, y + 1, wood, palette);
            if (legs) leg(terrain, p, y - 1, water, 24, wood.log(), palette);
            return;
        }
        var fence = wood.fence().defaultBlockState();
        for (int d = -1; d <= 1; d += 2) {
            // Join rails only across adjacent columns at the same height.
            if (!survey.raised(t + d) && (t + d < from || t + d > to) || survey.grade(t + d) != y
                    || !survey.point(t + d, outside(survey, t + d, side)).equals(neighbour(route, p, d)))
                continue;
            fence = BlockBits.with(fence, RoadBlocks.direction(route.eastWest(), d).getSerializedName(), "true");
        }
        set(terrain, p, y + 1, fence, palette);
    }

    private static Point neighbour(Route route, Point p, int d) {
        return route.eastWest() ? new Point(p.x() + d, p.z()) : new Point(p.x(), p.z() + d);
    }

    static boolean gullies(RoadTerrain terrain, Route route) {
        if (route.width() >= 5) return false;
        var survey = terrain.survey(route);
        var chunk = RoadCompat.center(terrain.level);
        int lo = route.eastWest() ? chunk.getMinBlockX() : chunk.getMinBlockZ();
        boolean placed = false;
        for (int t = Math.max(route.start(), lo); t <= Math.min(route.end(), lo + 15); t++) {
            var ends = gullyEnds(terrain, route, t);
            if (ends == null || terrain.mini(route, t) != null) continue;
            int l = ends[0], r = ends[1];
            var look = terrain.character(route);
            var palette = terrain.materials;
            var wood = Timber.of(quiet(look.style(t)), look.region(t).timber(), palette);
            // A few planks over a dip need no rails.
            if (r - l < 3) continue;
            // Short spans rest on the banks and need no intermediate legs.
            boolean legs = r - l > GULLY_SPAN && survey.viaduct(t) != null;
            for (int side = -1; side <= 1; side += 2) {
                int o = outside(survey, t, side);
                Point p = survey.point(t, o);
                if (crossed(terrain, route, p)) continue;
                rail(terrain, route, survey, t, side, p, survey.point(t, o + side), survey.grade(t), post(t, l, r),
                        r - l >= 8 || t == l && side < 0, l, r, legs, Integer.MIN_VALUE / 2, wood, palette);
                placed = true;
            }
        }
        return placed;
    }

    // Red mangrove is too loud for a few planks over a hollow.
    private static RoadStyle quiet(RoadStyle style) {
        return style == RoadStyle.WETLAND ? RoadStyle.DEEP_FOREST : style;
    }

    private static final int GULLY_SPAN = 22;

    private static boolean trestle(RouteSurvey survey, int t) {
        return survey.route.contains(t) && survey.built(t) == null && survey.viaduct(t) != null;
    }

    BlockState stone(BlockState state, Point p, int y) {
        var block = state.getBlock();
        if (style == RoadStyle.DESERT || style == RoadStyle.BADLANDS) {
            String red = style == RoadStyle.BADLANDS ? "red_" : "";
            String name = block == Blocks.STONE_BRICKS || block == Blocks.MOSSY_STONE_BRICKS
                    ? "cut_" + red + "sandstone"
                    : block == Blocks.CRACKED_STONE_BRICKS || block == Blocks.COBBLESTONE ? red + "sandstone"
                            : block == Blocks.POLISHED_ANDESITE || block == Blocks.SMOOTH_STONE
                                    ? "smooth_" + red + "sandstone"
                                    : block == Blocks.CHISELED_STONE_BRICKS ? "chiseled_" + red + "sandstone"
                                            : block == Blocks.STONE_BRICK_SLAB || block == Blocks.COBBLESTONE_SLAB
                                                    ? red + "sandstone_slab"
                                                    : block == Blocks.STONE_BRICK_STAIRS ? red + "sandstone_stairs"
                                                            : block == Blocks.STONE_BRICK_WALL ? red + "sandstone_wall"
                                                                    : null;
            return name == null ? state : RoadCompat.withPropertiesOf(BlockIds.or("minecraft:" + name, block), state);
        }
        if (style == null) return state;
        int damp = switch (style) {
            case JUNGLE, WETLAND -> 60;
            case DEEP_FOREST -> 45;
            case SNOWY -> 8;
            default -> 24;
        };
        if (blotch(salt + 19, p.x() + p.z(), y * 2) >= damp) return state;
        Block mossy = block == Blocks.STONE_BRICKS ? Blocks.MOSSY_STONE_BRICKS
                : block == Blocks.STONE_BRICK_SLAB ? Blocks.MOSSY_STONE_BRICK_SLAB
                        : block == Blocks.STONE_BRICK_STAIRS ? Blocks.MOSSY_STONE_BRICK_STAIRS
                                : block == Blocks.STONE_BRICK_WALL ? Blocks.MOSSY_STONE_BRICK_WALL : null;
        return mossy == null ? state : RoadCompat.withPropertiesOf(mossy, state);
    }

    void parapet(RoadTerrain terrain, RoadCell c, boolean bearing, RoadMaterials palette) {
        int t = c.row(), y = c.y();
        Point p = c.point();
        boolean end = t == left || t == right,
                pier = type == Type.STONE_HUMP ? end || t == (left + right) / 2 : bearing || end;
        if (pier) {
            put(terrain, p, y + 1, Blocks.CHISELED_STONE_BRICKS, palette);
            if (type == Type.STONE_HUMP && !end || !lit(terrain, p))
                put(terrain, p, y + 2, Blocks.STONE_BRICK_SLAB, palette);
            else {
                put(terrain, p, y + 2, Blocks.STONE_BRICK_WALL, palette);
                terrain.put(p, y + 3, Blocks.LANTERN.defaultBlockState(), palette);
            }
        } else
            put(terrain, p, y + 1, type == Type.STONE_HUMP && !slab(t) ? Blocks.STONE_BRICKS : Blocks.STONE_BRICK_SLAB,
                    palette);
    }

    private void put(RoadTerrain terrain, Point p, int y, Block block, RoadMaterials palette) {
        if (!palette.supports(block))
            block = block == Blocks.STONE_BRICK_WALL || block == Blocks.CHISELED_STONE_BRICKS ? Blocks.STONE_BRICKS
                    : block;
        var state = block.defaultBlockState();
        terrain.put(p, y, palette.usesLanterns() ? stone(state, p, y) : state, palette);
    }

    private void ivy(RoadTerrain terrain, RouteSurvey survey, int t, int side, int o, Point p) {
        // This chunk may own a row far from the bridge. Check ownership before reading the wall.
        if (!terrain.owns(p)) return;
        if (!terrain.materials.usesLanterns() || style == RoadStyle.DESERT || style == RoadStyle.BADLANDS
                || style == RoadStyle.SNOWY || t <= left || t >= right)
            return;
        int y = level(t), grown = blotch(salt + (side < 0 ? 41 : 43), t, 0), strand = roll(salt + 45, t, side, 100);
        if (grown < 62 || strand < 30) return;
        int from = y + strand % 2, length = 1 + strand % 3;
        Point face = survey.point(t, o - side);
        for (int h = from; h > from - length; h--) {
            var wall = terrain.level.getBlockState(new BlockPos(face.x(), h, face.z()));
            if (h <= y && (wall.isAir() || RoadBlocks.water(wall)) || h <= water + 1) return;
            set(terrain, p, h, RoadsideDecor.leaves(style, RoadsideFlora.OTHER, roll(salt + 47, t, h, 100)),
                    terrain.materials);
        }
    }

    private void greenery(RoadTerrain terrain, Route route, RouteSurvey survey, int end, int away) {
        for (int d = -2; d <= 4; d++)
            for (int side = -1; side <= 1; side += 2) {
                int t = end + away * d;
                if (!route.contains(t)) continue;
                int first = outside(survey, t, side);
                for (int k = d <= 0 ? 1 : 0; k <= 3; k++) {
                    Point p = survey.point(t, first + side * k);
                    if (!terrain.owns(p) || roll(salt + 53, p.x(), p.z(), 100) >= 88 - 12 * Math.max(0, d) - 10 * k
                            || crossed(terrain, route, p) || terrain.onRoad(route, p, 0))
                        continue;
                    RoadsideDecor.sprout(terrain, p, style, level(end), salt);
                }
            }
    }
}
