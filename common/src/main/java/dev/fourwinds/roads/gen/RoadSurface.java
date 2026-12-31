package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadVersion;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.route.RouteSurvey;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * {@link RoadPaving} prepares the foundation. This class chooses the surface and its cover. If a style adds
 * snow, moss or plants, {@link #cover} must also recognise them during clearance before lighting.
 */
final class RoadSurface {
    private static final int BLEND = 6, APRON = 8, TEMPLE = 64;

    private enum Way { PLAIN, CORDUROY, WINTER, CARAVAN, STEPPE, FOREST, JUNGLE, RUINED, MIXED }

    private final RoadTerrain terrain;
    private final RoadCell c;
    private final RoadFinish.Rows rows;
    private final RouteSurvey survey;
    private final long seed, salt;
    private final int t, offset;
    final RoadStyle style;
    // Logs need a single style across the full row, even at a biome boundary.
    private final RoadStyle rowStyle;
    final RouteImportance importance;
    private final RegionCharacter area;
    private final boolean vanilla, overgrown, kept, mixed;
    private Block own;

    RoadSurface(RoadTerrain terrain, RoadCell c) {
        this.terrain = terrain;
        this.c = c;
        rows = terrain.finish.rows(c.route());
        survey = rows.survey;
        seed = terrain.level.getSeed();
        salt = salt(seed, c.route());
        t = c.row();
        offset = c.offset();
        var own = rows.style(t);
        var row = own;
        mixed = RoadMix.laid(terrain);
        int boundary = rows.toStyleBoundary(t);
        if (mixed) {
            // Logs are laid a whole row at a time, so only they change over in rows.
            if (boundary < 2 * BLEND && blotch(salt + 499, t, 0) * 2 * BLEND < 50 * (2 * BLEND - boundary)
                    && rows.otherStyle(t) != null)
                row = rows.otherStyle(t);
            own = RoadMix.style(rows, salt, t, offset, c.ground().state());
        } else if (boundary < BLEND) {
            var other = rows.otherStyle(t);
            if (other != null && blotch(salt + 499, t, offset) * BLEND < 50 * (BLEND - boundary)) own = other;
            if (other != null && blotch(salt + 499, t, 0) * BLEND < 50 * (BLEND - boundary)) row = other;
        }
        style = own;
        rowStyle = row;
        importance = rows.importance;
        area = rows.region(t);
        vanilla = terrain.materials.usesLanterns();
        overgrown = importance == RouteImportance.MINOR || importance == RouteImportance.ANCIENT;
        kept = importance == RouteImportance.MAIN;
    }

    /**
     * Adjust the amount of grass between the ruts for traffic.
     * Leave ordinary roads on the original wear pattern.
     */
    Tread tread(int depth) {
        var path = c.route();
        long s = salt(seed, path);
        if (mixed && importance != RouteImportance.ANCIENT) {
            // The verge keeps its turf or sand where the mix leaves the ground as it is.
            boolean open = depth <= 0 && !c.junction() && !corduroy() && RoadBlocks.softVerge(c.ground().state())
                    && mix(false) == null;
            return open ? Tread.TURF : Tread.EARTH;
        }
        int wear = field(s, t, offset, 7, 2);
        if (rutted(seed, path, t) && straight(path, t)) {
            int first = rut(seed, path, t);
            for (int side = 0; side < 2; side++) {
                if (offset != first + 2 * side || field(s + 141 + 12 * side, t, 0, 6, 1) <= 38) continue;
                if (wear > 88) return Tread.GRAVEL;
                return wear < 18 ? Tread.EARTH : Tread.PATH;
            }
            if (offset == first + 1 && field(s + 131, t, 0, 11, 1) > (overgrown ? 30 : kept ? 60 : 48)
                    && wear > (overgrown ? 10 : 22))
                return Tread.TURF;
        }
        int verge = field(s + 97, t, 0, 23, 1) < 50 ? -1 : 1;
        if (depth <= 0 && Integer.signum(offset) == verge
                && field(s + 113, t, offset, 4, 1) > (overgrown ? 42 : kept ? 68 : 58))
            return Tread.TURF;
        if (overgrown) {
            if (blotch(s + 457, t, offset) > 80) return Tread.TURF;
            if (depth <= 0 && field(s + 461, t, offset, 5, 1) > 62) return Tread.TURF;
        }
        int patch = blotch(s + 29, t, offset);
        if (patch > 70) return Tread.PATH;
        if (patch < 13 || wear < 7) return Tread.GRAVEL;
        return Tread.EARTH;
    }

    /** True where the game had laid snow on this tile's ground. Asked before the tile is cleared. */
    boolean snowed() {
        var ground = c.ground();
        var above = terrain.level.getBlockState(new BlockPos(c.point().x(), ground.y() + 1, c.point().z()));
        if (above.is(Blocks.SNOW)) return true;
        var state = ground.state();
        return state.hasProperty(BlockStateProperties.SNOWY) && state.getValue(BlockStateProperties.SNOWY);
    }

    Block footing(Block usual) {
        if (style == RoadStyle.DESERT) return Blocks.SANDSTONE;
        if (style == RoadStyle.BADLANDS) return safe(Blocks.RED_SANDSTONE, Blocks.SANDSTONE);
        return usual;
    }

    private Block paving;
    private BlockState cover;
    private boolean turf, natural, crossLog;
    private int grade;

    boolean pave(int level, boolean track, boolean worn, Tread tread, Block footing, boolean snowed) {
        var route = c.route();
        var ground = c.ground();
        var floor = new BlockPos(c.point().x(), c.y(), c.point().z());
        int fill = c.y() - ground.y();
        boolean grassy = RoadBlocks.softVerge(ground.state());
        int patch = field(salt, t, offset, 13, 4);
        int leftRut = leftWheelOffset(salt, t, c.width());
        boolean wheel = rutted(seed, route, t) && straight(route, t) && (offset == leftRut || offset == leftRut + 2);
        int age = wear(seed, route, t);
        boolean bareRock = RoadBlocks.rockSurface(ground.state());
        boolean stoneBed = fill <= -2 || bareRock;
        boolean sand = sandCountry();
        // Beside a stone deck the setts continue in the deck's own stone, even across a sandy bank.
        boolean sandy = sand || ground.state().is(BlockTags.SAND) && !(level >= PAVED && survey.palette(t) != null);
        String soil = terrain.materials.localSoil(ground.state());
        grade = level;
        Way way = Way.PLAIN;
        if (c.rise() != 0)
            step(sand, sandy, bareRock, track);
        else {
            way = way(level, stoneBed);
            switch (way) {
                case RUINED -> ruined(level >= PAVED);
                case CORDUROY -> logs();
                case WINTER -> winter(level);
                case CARAVAN -> caravan(level, bareRock, leftRut);
                case MIXED -> mixed(grassy);
                case STEPPE -> steppe(leftRut);
                case FOREST -> forest(level, worn, tread, stoneBed, sandy, wheel, patch, age);
                case JUNGLE -> jungle(level, worn, tread, stoneBed, sandy, wheel, patch, age);
                default -> plain(level, worn, tread, stoneBed, sandy, wheel, patch, age, grassy, soil);
            }
        }
        // Restore snow from the pre-clearance survey. Winter roads already include snow in the surface mix.
        if (snowed && way != Way.WINTER
                && (way != Way.MIXED || terrain.finish.depth(route, t, offset) <= 0 && paving != RoadCompat.DIRT_PATH))
            cover = Blocks.SNOW.defaultBlockState();
        if (natural) {
            cover(floor);
            return true;
        }
        if (turf) {
            // Keep the original turf between the ruts even when the road has moved up or down.
            if (RoadApi.replaceable(terrain.level.getBlockState(floor.below())))
                terrain.put(c.point(), c.y() - 1, footing);
            if (ground.y() != c.y() || terrain.level.getBlockState(floor) != ground.state())
                terrain.level.setBlock(floor, ground.state(), 2);
            cover(floor);
            return true;
        }
        // Loose stone and soft ground need a bed, and any tread over a cave pocket gets a stone course beneath it.
        if (RoadApi.replaceable(terrain.level.getBlockState(floor.below()))) terrain.put(c.point(), c.y() - 1, footing);
        var deckStone = !sandy && grade >= PAVED ? survey.palette(t) : null;
        var palette = deckStone != null ? deckStone : terrain.materials;
        if (own != null) {
            crossLog = own instanceof RotatedPillarBlock;
            soil = null;
        } else if (!palette.supports(paving)) paving = fallback(paving);
        var light = own != null ? state(own) : RoadMaterials.withSoil(palette.state(state(paving)), soil);
        if (own == null && !vanilla && c.headroom() == 0
                && (mixed ? way == Way.MIXED || c.rise() != 0
                        : c.rise() == 0 && way == Way.PLAIN && !c.edgeTile()
                                && grade >= GRAVELLED)
                && RoadConfig.ROADS_AND_ROOFS.get())
            light = palette.roadBlock(paving, light);
        terrain.level.setBlock(floor, light, 2);
        if (soil != null && (paving == RoadCompat.DIRT_PATH || paving == Blocks.COARSE_DIRT
                || paving == RoadGame.EARTH_STAIRS || paving == RoadGame.EARTH_SLAB)) {
            terrain.clearance.soilFinish(terrain.level, floor, ground.y(), light, light);
        }
        // A broken line of litter or moss can reach the outer stones. Keep the wheel tracks,
        // steps, junctions and the approaches to bridges clear. Snow and existing cover win.
        if (vanilla && cover == null && way == Way.PLAIN && c.rise() == 0 && c.headroom() == 0
                && grade >= GRAVELLED && grade < DRESSED_STONE && c.edgeTile() && !wheel && !c.junction()
                && !sandy && !rows.imperial && deckStone == null)
            vergeCover();
        cover(floor);
        return true;
    }

    private void vergeCover() {
        boolean damp = style == RoadStyle.WETLAND || style == RoadStyle.JUNGLE || style == RoadStyle.DEEP_FOREST;
        if (!damp && style != RoadStyle.TEMPERATE && style != RoadStyle.CHERRY) return;
        // Sample along one side, even where the width changes. Only query local settings for a patch.
        int side = Integer.signum(offset);
        int patch = field(salt + 719 * side, t, 0, 6, 1);
        if (patch < (damp ? 54 : 66) + (kept ? 7 : 0)) return;
        int x = c.point().x(), z = c.point().z();
        if (!RoadConfig.VERGE_DETAILS.at(x, z, x, z) || !RoadConfig.VERGE_PLANTS.at(x, z, x, z)) return;
        var leaves = BlockIds.state("minecraft:leaf_litter");
        if (leaves != null && (!damp || patch < 75))
            cover = litter(leaves);
        else
            cover = BlockIds.state("minecraft:moss_carpet");
    }

    private boolean sandCountry() { return style == RoadStyle.DESERT || style == RoadStyle.BADLANDS; }

    private Way way(int level, boolean stoneBed) {
        // A road below standing water runs in a masonry tunnel, whatever the country above it.
        if (c.headroom() > 0) return Way.PLAIN;
        if (ruin(offset)) return Way.RUINED;
        if (mixed) return !rows.imperial && corduroy() ? Way.CORDUROY : Way.MIXED;
        if (sandCountry()) return level >= PAVED || rows.imperial ? Way.PLAIN : Way.CARAVAN;
        if (rows.imperial) return Way.PLAIN;
        if (corduroy()) return Way.CORDUROY;
        if (level >= PAVED) return Way.PLAIN;
        if (style == RoadStyle.SNOWY) return terrain.materials.supports(Blocks.SNOW_BLOCK) ? Way.WINTER : Way.PLAIN;
        if (c.junction() || !apron(offset)) return Way.PLAIN;
        return switch (style) {
            case SAVANNA -> stoneBed ? Way.PLAIN : Way.STEPPE;
            case DEEP_FOREST -> Way.FOREST;
            case JUNGLE -> Way.JUNGLE;
            default -> Way.PLAIN;
        };
    }

    // Increase the share of broken paving toward jungle temples.
    // Use offset zero for a step so the whole row agrees.
    private boolean ruin(int at) {
        if (c.junction()) return false;
        if (importance == RouteImportance.ANCIENT) return true;
        if (style != RoadStyle.JUNGLE) return false;
        int temple = rows.toLandmark(t, "jungle");
        return temple < TEMPLE && blotch(salt + 361, t, at) < 95 * (TEMPLE - temple) / TEMPLE;
    }

    // Keep log rows on wet low ground and stop short of junctions and village streets.
    private boolean corduroy() {
        if (c.junction()) return false;
        boolean wet = rowStyle == RoadStyle.WETLAND
                || (rowStyle == RoadStyle.TEMPERATE || rowStyle == RoadStyle.CHERRY) && rows.lowland(t);
        return wet && (mixed ? rows.logRun(t) : rows.logs(t)) && apron(0);
    }

    // Fade out biome-specific materials near a junction. Use a single choice across a step.
    private boolean apron(int at) {
        var route = c.route();
        int d = Integer.MAX_VALUE;
        for (boolean first : new boolean[]{true, false}) {
            var kind = (first ? route.first() : route.last()).kind();
            if (kind == Route.End.JUNCTION || kind == Route.End.LANDMARK || kind == Route.End.RUIN) continue;
            d = Math.min(d, Math.abs(t - (first ? route.start() : route.end())));
        }
        return d >= APRON || blotch(salt + 503, t, at) * APRON < d * 100;
    }

    private Block mix(boolean whole) {
        int level = RoadMix.level(terrain, c.route(), t, offset);
        // Bare rock carries no trodden earth: a lane over it is laid with stones.
        if (level < GRAVELLED && RoadBlocks.rockSurface(c.ground().state())) level = GRAVELLED;
        var block = RoadMix.onGround(RoadMix.block(style, level, salt, c.point().x(), c.point().z(), t, offset,
                terrain.finish.depth(c.route(), t, offset), c.width(), RoadMix.wear(importance), whole, !vanilla),
                c.ground().state());
        own = terrain.swaps().swap(style, level, block);
        return block;
    }

    private void mixed(boolean grassy) {
        int level = RoadMix.level(terrain, c.route(), t, offset), depth = terrain.finish.depth(c.route(), t, offset);
        boolean open = (c.edgeTile()
                || RoadMix.rut(style, level, c.point().x(), c.point().z(), depth, c.width(), !vanilla)) && !c.junction()
                && grassy
                && c.rise() == 0 && c.ground().y() == c.y();
        var block = mix(!open);
        if (block == null) {
            natural = true;
            return;
        }
        // Lay the logs across the direction of travel.
        crossLog = block instanceof RotatedPillarBlock;
        paving = block;
        // Pebbles, flat stones and boards lie on level road only.
        if (c.junction() || c.rise() != 0 || c.raised() || !vanilla || own == RoadCompat.DIRT_PATH) return;
        var decal = RoadMix.decal(style, level, salt, c.point().x(), c.point().z(), t, offset, depth);
        if (decal == null) return;
        cover = decal.state();
        if (paving == RoadCompat.DIRT_PATH) paving = decal.under();
    }

    private void plain(int level, boolean worn, Tread tread, boolean stoneBed, boolean sandy, boolean wheel, int patch,
            int age,
            boolean grassy, String soil) {
        var ground = c.ground();
        if (worn) {
            if (c.junction() && tread == Tread.TURF) tread = Tread.EARTH;
            if (tread == Tread.TURF && RoadBlocks.turf(ground.state())) {
                keepTurf(overgrown ? 45 : 0);
                return;
            }
            boolean bareRock = RoadBlocks.rockSurface(ground.state());
            if (sandy)
                paving = ground.state().is(Blocks.RED_SAND) ? Blocks.RED_SAND : Blocks.SAND;
            else if (bareRock)
                paving = tread == Tread.GRAVEL ? Blocks.GRAVEL : Blocks.COBBLESTONE;
            else
                paving = tread == Tread.GRAVEL ? Blocks.GRAVEL
                        : tread == Tread.PATH ? RoadCompat.DIRT_PATH : Blocks.COARSE_DIRT;
            return;
        }
        grade = Math.max(level, GRAVELLED);
        int grass = overgrown ? 36 : kept ? 14 : 24;
        if (grade == GRAVELLED && !c.junction() && !stoneBed && !sandy && !wheel && c.edgeTile() && patch < grass
                && grassy && ground.y() == c.y()) {
            var floor = new BlockPos(c.point().x(), c.y(), c.point().z());
            if (soil != null)
                terrain.clearance.soilFinish(terrain.level, floor, ground.y(), ground.state(), ground.state());
            if (overgrown) cover = plant(45);
            natural = true;
            return;
        }
        paving = paving(grade, sandy, stoneBed, wheel, patch, age);
    }

    private Block paving(int grade, boolean sandy, boolean rock, boolean wheel, int patch, int age) {
        // Short staggered repairs, broad mineral patches and long wheel tracks have different scales.
        int course = Math.floorDiv(t + Math.floorMod(offset, 2), 3);
        int sett = roll(salt + 71, course, offset, 100);
        int mend = blotch(salt + 223, t, offset), bare = blotch(salt + 211, t, offset);
        if (sandCountry()) return sandstone(grade, sett, mend, bare, age, patch);
        if (sandy) {
            boolean red = c.ground().state().is(Blocks.RED_SAND);
            if (!rock && grade < DRESSED_STONE && (c.edgeTile() && !wheel || c.width() < 5 && patch < 46))
                return red ? Blocks.RED_SAND : Blocks.SAND;
            return grade >= DRESSED_STONE || patch > 65 ? (red ? Blocks.CUT_RED_SANDSTONE : Blocks.CUT_SANDSTONE)
                    : (red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE);
        }
        var wall = area.wall();
        int moss = wall == RegionCharacter.Wall.MOSSY ? 9 : 0;
        if (overgrown)
            moss += 16;
        else if (kept) moss -= 3;
        if (grade >= DRESSED_STONE) {
            if (c.edgeTile()) {
                // Keep the kerb flush with the setts.
                if (patch > 86 + (kept ? 6 : 0)) return Blocks.MOSSY_STONE_BRICKS;
                if (rows.imperial && field(salt + 787, t, Integer.signum(offset), 4, 1) < 23)
                    return area.kerb().block();
                return area.kerb().dressed();
            }
            if (overgrown && sett >= 10 && sett < 10 + moss / 2) return Blocks.CRACKED_STONE_BRICKS;
            return sett < 10 + moss ? Blocks.MOSSY_STONE_BRICKS : sett < 84 ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE;
        }
        if (grade == PAVED) {
            if (c.edgeTile()) return patch > 78 - (overgrown ? 14 : 0) ? Blocks.MOSSY_COBBLESTONE : area.kerb().block();
            if (age > 62 && bare > (kept ? 82 : 72)) return Blocks.GRAVEL;
            if (mend > 84) return wall == RegionCharacter.Wall.STONE_BRICK ? Blocks.STONE_BRICKS : area.kerb().block();
            if (sett < 9 + moss || rock && sett < 20 + moss) return Blocks.MOSSY_COBBLESTONE;
            return area.kerb() == RegionCharacter.Kerb.COBBLED_DEEPSLATE && sett >= 60 ? RoadCompat.COBBLED_DEEPSLATE
                    : Blocks.COBBLESTONE;
        }
        boolean lane = c.route().width() < 5;
        int worn = bare + (age - 50) / 4 + (kept ? -10 : overgrown ? 8 : 0);
        if (worn > 86) return RoadCompat.DIRT_PATH;
        if (worn > (c.edgeTile() ? 52 : 68)) return Blocks.COARSE_DIRT;
        if (c.edgeTile()) return !lane && mend > 82 ? Blocks.MOSSY_COBBLESTONE : Blocks.GRAVEL;
        if (lane) return mend > 84 && sett < 60 ? Blocks.COBBLESTONE : Blocks.GRAVEL;
        return mend > 58 ? (sett < 14 ? RoadCompat.TUFF : Blocks.COBBLESTONE) : Blocks.GRAVEL;
    }

    private Block sandstone(int grade, int sett, int mend, int bare, int age, int patch) {
        boolean red = style == RoadStyle.BADLANDS;
        Block sand = red ? Blocks.RED_SAND : Blocks.SAND, stone = red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE;
        Block cut = red ? Blocks.CUT_RED_SANDSTONE : Blocks.CUT_SANDSTONE,
                smooth = red ? Blocks.SMOOTH_RED_SANDSTONE : Blocks.SMOOTH_SANDSTONE;
        if (grade >= DRESSED_STONE) {
            if (c.edgeTile()) return smooth;
            return sett < 68 ? cut : sett < 88 ? stone : smooth;
        }
        if (grade == PAVED) {
            if (c.edgeTile()) return patch > 80 ? stone : cut;
            if (age > 62 && bare > 72) return sand;
            if (mend > 84) return cut;
            return stone;
        }
        return bare + (age - 50) / 4 > 70 ? sand : stone;
    }

    private void caravan(int level, boolean bareRock, int leftRut) {
        boolean red = style == RoadStyle.BADLANDS;
        Block sand = red ? Blocks.RED_SAND : Blocks.SAND, stone = red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE;
        Block smooth = red ? Blocks.SMOOTH_RED_SANDSTONE : Blocks.SMOOTH_SANDSTONE;
        int firm = field(salt + 301, t, 0, 37, 1);
        boolean line = straight(c.route(), t) && (offset == leftRut || offset == leftRut + 2);
        int v = blotch(salt + 307, t, offset) + (firm - 50) * 3 / 4 + (level >= GRAVELLED ? 10 : 0)
                + (line ? 22 : c.edgeTile() ? -30 : 0);
        if (bareRock) v += 30;
        paving = v > 100 ? smooth : v > 60 ? stone : sand;
    }

    private void winter(int level) {
        int v = blotch(salt + 311, t, offset);
        if (v > (level >= GRAVELLED ? 82 : 89))
            paving = blotch(salt + 313, t, offset) < 50 ? Blocks.GRAVEL : Blocks.COARSE_DIRT;
        else
            paving = Blocks.SNOW_BLOCK;
    }

    // Select the log for the whole row before adding local gaps.
    // Otherwise it breaks into unrelated patches of wood.
    private void logs() {
        int split = roll(salt + 367, t, 0, 4);
        int piece = split == 0 ? 0 : offset < split - 2 ? 0 : 1;
        boolean missing = roll(salt + 371, t, piece, 100) < (mixed ? 5 : 11);
        boolean shortLog = c.edgeTile() && c.width() >= 4 && roll(salt + 373, t, offset, 100) < 18;
        if (mixed && (missing || shortLog || c.edgeTile() && roll(salt + 375, t, offset, 100) < 9)) {
            int g = blotch(salt + 379, t, offset);
            paving = BlockBits.of(g < 74 ? "packed_mud|coarse_dirt" : "rooted_dirt|coarse_dirt").getBlock();
            return;
        }
        if (missing || shortLog) {
            int g = roll(salt + 379, t, offset, 100);
            Block mud = BlockIds.block("minecraft:mud"), packed = BlockIds.block("minecraft:packed_mud");
            if (g < 55)
                paving = mud != null ? mud : Blocks.COARSE_DIRT;
            else if (g < 68)
                paving = packed != null ? packed : RoadCompat.ROOTED_DIRT;
            else if (g < 84)
                paving = RoadCompat.MOSS_BLOCK;
            else
                paving = Blocks.COARSE_DIRT;
            return;
        }
        boolean stripped = roll(salt + 389, t, piece, 100) < 30;
        Block log;
        if (mixed && !mangroveGround()) {
            // Weathered logs of close tones: the pale stripped ones showed as bright bands.
            int w = roll(salt + 383, t, piece, 100);
            log = w < 72 ? Blocks.SPRUCE_LOG : w < 92 ? Blocks.STRIPPED_DARK_OAK_LOG : Blocks.STRIPPED_SPRUCE_LOG;
        } else if (mangroveGround()) {
            log = BlockIds.block(stripped ? "minecraft:stripped_mangrove_log" : "minecraft:mangrove_log");
            if (log == null) log = stripped ? Blocks.STRIPPED_OAK_LOG : Blocks.OAK_LOG;
        } else {
            int w = roll(salt + 383, t, piece, 100);
            log = w < 70 ? (stripped ? Blocks.STRIPPED_OAK_LOG : Blocks.OAK_LOG)
                    : w < 88 ? (stripped ? Blocks.STRIPPED_SPRUCE_LOG : Blocks.SPRUCE_LOG)
                            : (stripped ? Blocks.STRIPPED_DARK_OAK_LOG : Blocks.DARK_OAK_LOG);
        }
        paving = log;
        crossLog = true;
        if (blotch(salt + 397, t, offset) > 82
                && (!RoadConfig.NEW_LOOKS.get() || roll(salt + 1397, t, offset, 100) < 38))
            cover = RoadCompat.MOSS_CARPET.defaultBlockState();
    }

    private boolean mangroveGround() {
        var block = c.ground().state().getBlock();
        return block == BlockIds.block("minecraft:mud") || block == BlockIds.block("minecraft:muddy_mangrove_roots")
                || block == BlockIds.block("minecraft:mangrove_roots");
    }

    private void steppe(int leftRut) {
        boolean straight = straight(c.route(), t);
        boolean rut = straight && (offset == leftRut || offset == leftRut + 2);
        boolean between = straight && offset > leftRut && offset < leftRut + 2;
        boolean meadow = RoadBlocks.turf(c.ground().state());
        if (rut) {
            boolean deep = field(salt + 317, t, offset > leftRut ? 1 : 0, 9, 1) > 40;
            paving = deep ? RoadCompat.DIRT_PATH
                    : blotch(salt + 319, t, offset) > 55 ? RoadCompat.ROOTED_DIRT : Blocks.COARSE_DIRT;
            return;
        }
        if (between || !straight && !c.edgeTile() && blotch(salt + 323, t, offset) > 70) {
            if (meadow) {
                keepTurf(35);
                return;
            }
            paving = Blocks.COARSE_DIRT;
            return;
        }
        int v = blotch(salt + 327, t, offset);
        if (c.edgeTile() && v < 22 && meadow && c.ground().y() == c.y()) {
            keepTurf(45);
            return;
        }
        paving = v > 78 ? RoadCompat.DIRT_PATH
                : v > 40 ? Blocks.COARSE_DIRT : v > 22 ? RoadCompat.ROOTED_DIRT : Blocks.COARSE_DIRT;
    }

    private void forest(int level, boolean worn, Tread tread, boolean stoneBed, boolean sandy, boolean wheel, int patch,
            int age) {
        if (outer()) {
            int v = blotch(salt + 337, t, offset);
            paving = v < 40 ? Blocks.PODZOL
                    : v < 62 ? Blocks.COARSE_DIRT : v < 84 ? RoadCompat.MOSS_BLOCK : RoadCompat.ROOTED_DIRT;
            var litter = BlockIds.state("minecraft:leaf_litter");
            if (litter != null && blotch(salt + 341, t, offset) > 45) cover = litter(litter);
            return;
        }
        trodden(level, worn, tread, stoneBed, sandy, wheel, patch, age);
        if (turf || paving == null) return;
        if (blotch(salt + 343, t, offset) > 84)
            paving = RoadCompat.ROOTED_DIRT;
        else if (blotch(salt + 347, t, offset) > 88) paving = RoadCompat.MOSS_BLOCK;
    }

    private void jungle(int level, boolean worn, Tread tread, boolean stoneBed, boolean sandy, boolean wheel, int patch,
            int age) {
        if (outer()) {
            int v = blotch(salt + 351, t, offset);
            if (v >= 35 && v < 60 && RoadBlocks.turf(c.ground().state())) {
                keepTurf(40);
                return;
            }
            paving = v < 35 ? RoadCompat.MOSS_BLOCK : v < 85 ? Blocks.COARSE_DIRT : Blocks.MOSSY_COBBLESTONE;
            return;
        }
        trodden(level, worn, tread, stoneBed, sandy, wheel, patch, age);
        if (turf || paving == null) return;
        if (blotch(salt + 353, t, offset) > 80)
            paving = RoadCompat.MOSS_BLOCK;
        else if (blotch(salt + 359, t, offset) > 90) paving = Blocks.MOSSY_COBBLESTONE;
    }

    // Leave the forest floor at both edges. Wider roads can spare part of the next column too.
    private boolean outer() {
        if (c.edgeTile()) return true;
        return c.width() >= 5 && terrain.finish.depth(c.route(), t, offset) == 1 && blotch(salt + 331, t, offset) > 62;
    }

    private void trodden(int level, boolean worn, Tread tread, boolean stoneBed, boolean sandy, boolean wheel,
            int patch, int age) {
        if (worn) {
            if (tread == Tread.TURF && RoadBlocks.turf(c.ground().state())) {
                keepTurf(overgrown ? 45 : 0);
                return;
            }
            boolean bareRock = RoadBlocks.rockSurface(c.ground().state());
            if (bareRock)
                paving = tread == Tread.GRAVEL ? Blocks.GRAVEL : Blocks.COBBLESTONE;
            else
                paving = tread == Tread.GRAVEL ? Blocks.GRAVEL
                        : tread == Tread.PATH ? RoadCompat.DIRT_PATH : Blocks.COARSE_DIRT;
            return;
        }
        grade = Math.max(level, GRAVELLED);
        paving = paving(grade, sandy, stoneBed, wheel, patch, age);
    }

    private void ruined(boolean anchored) {
        int share;
        if (importance == RouteImportance.ANCIENT) {
            int stretch = field(salt + 401, t, 0, 23, 1);
            share = clamp((stretch - 25) * 3 / 2, 0, 72) + (anchored ? 10 : 0);
        } else {
            int temple = rows.toLandmark(t, "jungle");
            share = 40 + 45 * Math.max(0, TEMPLE - temple) / TEMPLE;
        }
        if (c.edgeTile()) share -= 25;
        boolean stone = blotch(salt + 409, t, offset) < share;
        if (!stone) {
            if (RoadBlocks.turf(c.ground().state())) {
                keepTurf(45);
                return;
            }
            int g = blotch(salt + 413, t, offset);
            paving = g < 40 ? RoadCompat.MOSS_BLOCK : Blocks.COARSE_DIRT;
            return;
        }
        int r = roll(salt + 417, Math.floorDiv(t + Math.floorMod(offset, 2), 2), offset, 100);
        Block block = r < 30 ? Blocks.MOSSY_STONE_BRICKS
                : r < 48 ? Blocks.CRACKED_STONE_BRICKS
                        : r < 58 ? Blocks.STONE_BRICKS
                                : r < 82 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE;
        if (roll(salt + 419, t, offset, 100) < 9) {
            var slab = slab(block);
            if (slab != null) block = slab;
        }
        paving = block;
        if (blotch(salt + 421, t, offset) > 78
                && (!RoadConfig.NEW_LOOKS.get() || roll(salt + 1421, t, offset, 100) < 38))
            cover = RoadCompat.MOSS_CARPET.defaultBlockState();
    }

    private void step(boolean sand, boolean sandy, boolean bareRock, boolean track) {
        var route = c.route();
        grade = terrain.finish.level(route, t, 0);
        boolean landing = c.half();
        if (mixed && !ruin(0) && !rows.imperial && !corduroy()) {
            int level = RoadBlocks.rockSurface(c.ground().state()) || !track ? Math.max(grade, GRAVELLED) : grade;
            paving = RoadMix.step(style, level, salt, t, offset, terrain.finish.depth(route, t, offset), landing,
                    !vanilla);
            own = terrain.swaps().step(style, level, paving);
            return;
        }
        if (mixed && sand && blotch(salt + 229, t, offset) > 38) {
            var tread = BlockBits.of(landing ? "mud_brick_slab|granite_slab" : "mud_brick_stairs|granite_stairs");
            paving = tread == null ? Blocks.SANDSTONE_STAIRS : tread.getBlock();
        } else if (sand && style == RoadStyle.BADLANDS)
            paving = landing ? Blocks.RED_SANDSTONE_SLAB : Blocks.RED_SANDSTONE_STAIRS;
        else if (sandy)
            paving = landing ? Blocks.SANDSTONE_SLAB : Blocks.SANDSTONE_STAIRS;
        else if (ruin(0))
            paving = landing ? Blocks.MOSSY_STONE_BRICK_SLAB : Blocks.MOSSY_COBBLESTONE_STAIRS;
        else if (!rows.imperial && corduroy())
            paving = landing ? Blocks.SPRUCE_SLAB : Blocks.SPRUCE_STAIRS;
        else if (grade >= DRESSED_STONE)
            paving = landing ? Blocks.STONE_BRICK_SLAB : Blocks.STONE_BRICK_STAIRS;
        else if (grade >= GRAVELLED || !track || bareRock || style == RoadStyle.SNOWY) {
            boolean mossy = style != RoadStyle.SNOWY && blotch(salt + 229, t, offset) > (overgrown ? 50 : 70);
            // Match dark stone on the level rows so stairs don't form bright bands across the road.
            boolean dark = !mixed && !mossy && area.kerb() == RegionCharacter.Kerb.COBBLED_DEEPSLATE
                    && roll(salt + 233, t, offset, 100) < 55;
            paving = landing
                    ? (mossy ? Blocks.MOSSY_COBBLESTONE_SLAB
                            : dark ? RoadCompat.COBBLED_DEEPSLATE_SLAB : Blocks.COBBLESTONE_SLAB)
                    : (mossy ? Blocks.MOSSY_COBBLESTONE_STAIRS
                            : dark ? RoadCompat.COBBLED_DEEPSLATE_STAIRS : Blocks.COBBLESTONE_STAIRS);
        } else
            paving = landing ? RoadGame.EARTH_SLAB : RoadGame.EARTH_STAIRS;
    }

    /** The half slab of a full block, from its name ({@code stone_bricks} gives {@code stone_brick_slab}), or null. */
    static Block slab(Block full) {
        var id = RoadApi.blockId(full);
        if (!id.getNamespace().equals("minecraft")) return null;
        String path = id.getPath();
        if (path.endsWith("_bricks")) path = path.substring(0, path.length() - 1);
        return BlockIds.block("minecraft:" + path + "_slab");
    }

    private void keepTurf(int plants) {
        turf = true;
        paving = null;
        if (plants > 0) cover = plant(plants);
    }

    private BlockState plant(int chance) {
        if (!vanilla || style == RoadStyle.SNOWY || blotch(salt + 443, t, offset) < 100 - chance) return null;
        int r = roll(salt + 449, t, offset, 100);
        if (style == RoadStyle.SAVANNA || style == RoadStyle.DESERT || style == RoadStyle.BADLANDS) {
            var dry = BlockIds.state("minecraft:short_dry_grass");
            if (dry != null && r < 60) return dry;
            return RoadVersion.SHORT_GRASS.defaultBlockState();
        }
        boolean shade = style == RoadStyle.DEEP_FOREST || style == RoadStyle.JUNGLE || style == RoadStyle.WETLAND;
        if (r < (shade ? 30 : 12)) return Blocks.FERN.defaultBlockState();
        if (r >= 92 && (style == RoadStyle.TEMPERATE || style == RoadStyle.CHERRY)) {
            Block[] flowers = {Blocks.DANDELION, Blocks.POPPY, Blocks.OXEYE_DAISY, Blocks.AZURE_BLUET,
                    Blocks.CORNFLOWER};
            return flowers[roll(salt + 451, t, offset, flowers.length)].defaultBlockState();
        }
        return RoadVersion.SHORT_GRASS.defaultBlockState();
    }

    private BlockState litter(BlockState litter) {
        litter = with(litter, "segment_amount", String.valueOf(1 + roll(salt + 457, t, offset, 4)));
        return with(litter, "facing", new String[]{"north", "east", "south", "west"}[roll(salt + 463, t, offset, 4)]);
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static BlockState with(BlockState state, String name, String value) {
        var property = state.getBlock().getStateDefinition().getProperty(name);
        return property == null ? state : with(state, property, value);
    }

    // Place cover only where the block can survive. TerraFirmaCraft keeps snow only.
    private void cover(BlockPos floor) {
        if (cover == null) return;
        if (!vanilla && !cover.is(Blocks.SNOW)) return;
        var above = floor.above();
        if (!terrain.reachable(above) || !terrain.level.getBlockState(above).isAir()
                || !cover.canSurvive(terrain.level, above))
            return;
        terrain.level.setBlock(above, cover, 2);
    }

    /** Preserve these blocks when clearing the finished road before lighting. */
    static boolean isCover(BlockState state) {
        if (state.is(Blocks.SNOW) || state.is(RoadCompat.MOSS_CARPET) || state.is(RoadVersion.SHORT_GRASS)
                || state.is(Blocks.FERN)
                || state.is(BlockTags.SMALL_FLOWERS))
            return true;
        var block = state.getBlock();
        if (block instanceof net.minecraft.world.level.block.ButtonBlock) return true;
        return block == BlockIds.block("minecraft:leaf_litter") || block == BlockIds.block("minecraft:short_dry_grass");
    }

    private BlockState state(Block block) {
        var state = block.defaultBlockState();
        if (crossLog && block instanceof RotatedPillarBlock)
            return state.setValue(RotatedPillarBlock.AXIS, RoadBlocks.axis(!c.route().eastWest()));
        return RoadPaving.floorState(c, block);
    }

    private Block safe(Block wanted, Block fallback) { return terrain.materials.supports(wanted) ? wanted : fallback; }

    private Block fallback(Block block) {
        String path = RoadApi.blockId(block).getPath();
        if (path.contains("sandstone")) {
            if (block instanceof StairBlock) return Blocks.SANDSTONE_STAIRS;
            if (path.endsWith("_slab")) return Blocks.SANDSTONE_SLAB;
            return path.startsWith("smooth") || path.startsWith("cut") ? Blocks.CUT_SANDSTONE : Blocks.SANDSTONE;
        }
        if (block instanceof StairBlock) return Blocks.COBBLESTONE_STAIRS;
        if (block == Blocks.MOSSY_STONE_BRICK_SLAB) return Blocks.MOSSY_COBBLESTONE_SLAB;
        if (block == RoadCompat.COBBLED_DEEPSLATE_SLAB) return Blocks.COBBLESTONE_SLAB;
        if (path.endsWith("_slab")) return Blocks.STONE_BRICK_SLAB;
        if (block == RoadCompat.COBBLED_DEEPSLATE) return Blocks.COBBLESTONE;
        if (block == Blocks.MOSSY_COBBLESTONE || block == Blocks.MOSSY_STONE_BRICKS
                || block == Blocks.CRACKED_STONE_BRICKS)
            return Blocks.COBBLESTONE;
        if (path.contains("log")) return Blocks.OAK_LOG;
        if (block.defaultBlockState().is(BlockTags.SAND)) return Blocks.SAND;
        if (RoadBlocks.rockSurface(block.defaultBlockState()) || block == Blocks.STONE_BRICKS)
            return Blocks.COBBLESTONE;
        return Blocks.COARSE_DIRT;
    }
}
