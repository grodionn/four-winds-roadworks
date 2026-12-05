package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * What grows beside a road in a biome: which trees stand there (for stumps, log piles and the trees of an avenue) and
 * which small plants come up on the verge. Read from the biome's name and, failing that, its vanilla tags, so modded
 * biomes find their place too. Blocks that only newer versions have are looked up by id and left out where missing.
 */
enum RoadsideFlora {
    PLAINS(false,"$grass*6 dandelion*2 poppy*2 oxeye_daisy azure_bluet cornflower bush*2"),
    FOREST(true,"$grass*4 fern*3 poppy dandelion lily_of_the_valley bush*2 leaf_litter*3"),
    BIRCH(true,"$grass*4 fern lily_of_the_valley wildflowers*3 leaf_litter*2 bush"),
    FLOWER(true,"allium red_tulip orange_tulip white_tulip pink_tulip oxeye_daisy cornflower lily_of_the_valley dandelion poppy $grass*2"),
    DARK(true,"fern*3 $grass*2 leaf_litter*3 brown_mushroom*2 red_mushroom"),
    PALE(true,"fern $grass leaf_litter*2 brown_mushroom"),
    TAIGA(true,"fern*5 $grass*2"),
    OLD_TAIGA(true,"fern*5 $grass"),
    SNOWY_TAIGA(true,""),
    SNOWY(false,""),
    MEADOW(false,"$grass*3 cornflower allium oxeye_daisy dandelion poppy azure_bluet wildflowers*2"),
    SAVANNA(false,"$grass*5 short_dry_grass*3 tall_dry_grass*2 dandelion"),
    DESERT(false,"dead_bush*4 short_dry_grass*2 tall_dry_grass"),
    BADLANDS(false,"dead_bush*4 short_dry_grass*2 tall_dry_grass"),
    SWAMP(false,"$grass*3 fern*2 blue_orchid*2 firefly_bush"),
    MANGROVE(false,""),
    JUNGLE(true,"fern*4 $grass*3 bush"),
    CHERRY(true,"pink_petals*4 $grass*3"),
    OTHER(false,"$grass*4 dandelion poppy");

    /** Trees stand here, so a road through it has felled some. */
    final boolean woodland;
    private final String spec;
    private volatile BlockState[] plants;

    RoadsideFlora(boolean woodland,String spec) {
        this.woodland=woodland;
        this.spec=spec;
    }

    private static final ConcurrentHashMap<Holder<Biome>,RoadsideFlora> KNOWN=new ConcurrentHashMap<>();
    private static final TagKey<Biome> IS_FOREST=tag("is_forest"), IS_TAIGA=tag("is_taiga"), IS_JUNGLE=tag("is_jungle"),
            IS_SAVANNA=tag("is_savanna"), IS_BADLANDS=tag("is_badlands");

    private static TagKey<Biome> tag(String path) { return TagKey.create(RoadApi.BIOME,RoadGame.id("minecraft",path)); }

    static RoadsideFlora of(Holder<Biome> biome) {
        var known=KNOWN.get(biome);
        if (known!=null) return known;
        var found=classify(biome);
        if (KNOWN.size()<4096) KNOWN.put(biome,found);
        return found;
    }

    private static RoadsideFlora classify(Holder<Biome> biome) {
        String name=biome.unwrapKey().map(key->RoadGame.keyId(key).getPath()).orElse("").toLowerCase(Locale.ROOT);
        boolean snowy=has(name,"snow","frozen","ice","tundra","glacier","frost");
        if (has(name,"cherry","sakura")) return snowy?SNOWY_TAIGA:CHERRY;
        if (has(name,"pale_garden")) return PALE;
        if (has(name,"dark_forest","black_forest","ebony","dark_wood")) return DARK;
        if (has(name,"mangrove")) return MANGROVE;
        boolean conifer=has(name,"taiga","pine","spruce","conifer","boreal","fir","redwood","sequoia","grove");
        if (snowy) return conifer || has(name,"forest","wood")?SNOWY_TAIGA:SNOWY;
        if (conifer) return has(name,"old_growth","redwood","sequoia","giant")?OLD_TAIGA:TAIGA;
        if (has(name,"birch","aspen")) return BIRCH;
        if (has(name,"flower")) return FLOWER;
        if (has(name,"jungle","bamboo","rainforest","tropic")) return JUNGLE;
        if (has(name,"savanna","steppe","shrubland","outback","scrub")) return SAVANNA;
        if (has(name,"badlands","mesa","canyon")) return BADLANDS;
        if (has(name,"desert","dune")) return DESERT;
        if (has(name,"swamp","marsh","bog","fen","bayou","wetland")) return SWAMP;
        if (has(name,"meadow","prairie","lavender")) return MEADOW;
        if (has(name,"forest","wood")) return FOREST;
        if (has(name,"plains","field","grassland")) return PLAINS;
        if (biome.is(IS_TAIGA)) return TAIGA;
        if (biome.is(IS_JUNGLE)) return JUNGLE;
        if (biome.is(IS_SAVANNA)) return SAVANNA;
        if (biome.is(IS_BADLANDS)) return BADLANDS;
        if (biome.is(IS_FOREST)) return FOREST;
        return OTHER;
    }

    private static boolean has(String name,String... parts) {
        for (String part:parts) if (name.contains(part)) return true;
        return false;
    }

    // ---- trees --------------------------------------------------------------------------------------------

    /** A kind of tree: its log and its leaves, with a fallback where this version of the game lacks the wood. */
    enum Wood {
        OAK, BIRCH, SPRUCE, DARK_OAK, ACACIA, JUNGLE, CHERRY, PALE_OAK, MANGROVE;

        Block log() {
            return switch (this) {
                case OAK -> Blocks.OAK_LOG;
                case BIRCH -> Blocks.BIRCH_LOG;
                case SPRUCE -> Blocks.SPRUCE_LOG;
                case DARK_OAK -> Blocks.DARK_OAK_LOG;
                case ACACIA -> Blocks.ACACIA_LOG;
                case JUNGLE -> Blocks.JUNGLE_LOG;
                case CHERRY -> BlockIds.or("minecraft:cherry_log",Blocks.BIRCH_LOG);
                case PALE_OAK -> BlockIds.or("minecraft:pale_oak_log",Blocks.DARK_OAK_LOG);
                case MANGROVE -> BlockIds.or("minecraft:mangrove_log",Blocks.OAK_LOG);
            };
        }

        Block leaves() {
            return switch (this) {
                case OAK -> Blocks.OAK_LEAVES;
                case BIRCH -> Blocks.BIRCH_LEAVES;
                case SPRUCE -> Blocks.SPRUCE_LEAVES;
                case DARK_OAK -> Blocks.DARK_OAK_LEAVES;
                case ACACIA -> Blocks.ACACIA_LEAVES;
                case JUNGLE -> Blocks.JUNGLE_LEAVES;
                case CHERRY -> BlockIds.or("minecraft:cherry_leaves",Blocks.BIRCH_LEAVES);
                case PALE_OAK -> BlockIds.or("minecraft:pale_oak_leaves",Blocks.DARK_OAK_LEAVES);
                case MANGROVE -> BlockIds.or("minecraft:mangrove_leaves",Blocks.OAK_LEAVES);
            };
        }
    }

    /** The trees that grow wild here, for a stump or a log pile; null where none do. */
    Wood wildWood(int pick100) {
        return switch (this) {
            case FOREST, FLOWER -> pick100<70?Wood.OAK:Wood.BIRCH;
            case BIRCH -> Wood.BIRCH;
            case DARK -> pick100<85?Wood.DARK_OAK:Wood.OAK;
            case PALE -> Wood.PALE_OAK;
            case TAIGA, OLD_TAIGA, SNOWY_TAIGA -> Wood.SPRUCE;
            case JUNGLE -> Wood.JUNGLE;
            case CHERRY -> Wood.CHERRY;
            case SWAMP -> Wood.OAK;
            case SAVANNA -> Wood.ACACIA;
            default -> null;
        };
    }

    /**
     * The tree planted along the last stretch before a village of this style, here, or null where people plant none:
     * cherry in a cherry grove, oak and birch in temperate country, acacia in the savanna, spruce in snowy taiga, dark
     * oak in a dark forest and spruce in old taiga, jungle trees in the jungle, oak in a swamp.
     */
    Wood avenueWood(RoadStyle style,int pick100) {
        return switch (style) {
            case CHERRY -> Wood.CHERRY;
            case SAVANNA -> Wood.ACACIA;
            case SNOWY -> this==SNOWY_TAIGA || this==TAIGA || this==OLD_TAIGA?Wood.SPRUCE:null;
            case DEEP_FOREST -> this==TAIGA || this==OLD_TAIGA || this==SNOWY_TAIGA?Wood.SPRUCE:this==PALE?Wood.PALE_OAK:Wood.DARK_OAK;
            case JUNGLE -> Wood.JUNGLE;
            case WETLAND -> this==MANGROVE?null:Wood.OAK;
            case DESERT, BADLANDS -> null;
            case TEMPERATE -> switch (this) {
                case SNOWY, DESERT, BADLANDS, MANGROVE -> null;
                case TAIGA, OLD_TAIGA, SNOWY_TAIGA -> Wood.SPRUCE;
                case BIRCH -> pick100<75?Wood.BIRCH:Wood.OAK;
                case SAVANNA -> Wood.ACACIA;
                case CHERRY -> Wood.CHERRY;
                case DARK -> Wood.DARK_OAK;
                default -> pick100<60?Wood.OAK:Wood.BIRCH;
            };
        };
    }

    // ---- plants -------------------------------------------------------------------------------------------

    /** True where something grows on the verge at all. */
    boolean green() { return !spec.isEmpty(); }

    /** Out of every hundred verge blocks in a patch, how many carry a plant. Dry and shaded country has fewer. */
    int density() {
        return switch (this) {
            case DESERT, BADLANDS -> 18;
            case DARK, PALE, OLD_TAIGA -> 30;
            case SAVANNA, SWAMP -> 40;
            case FLOWER, MEADOW -> 55;
            default -> 45;
        };
    }

    /** One of the plants of this country, picked by a roll; null if none. Single-block plants only. */
    BlockState plant(long salt,int a,int b) {
        var all=plants();
        if (all.length==0) return null;
        var state=all[roll(salt,a,b,all.length)];
        // Petals, wildflowers and leaf litter come in clumps of one to four, turned any way.
        state=withInt(state,"flower_amount",1+roll(salt+1,a,b,4));
        state=withInt(state,"segment_amount",1+roll(salt+1,a,b,4));
        return withFacing(state,Direction.from2DDataValue(roll(salt+2,a,b,4)));
    }

    private BlockState[] plants() {
        var known=plants;
        if (known!=null) return known;
        var list=new ArrayList<BlockState>();
        for (String token:spec.split(" ")) {
            if (token.isEmpty()) continue;
            int star=token.indexOf('*');
            String id=star<0?token:token.substring(0,star);
            int weight=star<0?1:Integer.parseInt(token.substring(star+1));
            BlockState state=id.equals("$grass")?RoadVersion.SHORT_GRASS.defaultBlockState():BlockIds.state("minecraft:"+id);
            if (state==null) continue;
            for (int i=0;i<weight;i++) list.add(state);
        }
        known=list.toArray(new BlockState[0]);
        plants=known;
        return known;
    }

    static BlockState withInt(BlockState state,String name,int value) {
        var property=state.getBlock().getStateDefinition().getProperty(name);
        return property==null?state:with(state,property,value);
    }

    static BlockState withFacing(BlockState state,Direction facing) {
        var property=state.getBlock().getStateDefinition().getProperty("facing");
        return property==null?state:with(state,property,facing);
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state,Property<T> property,Object value) {
        if (!property.getValueClass().isInstance(value) || !property.getPossibleValues().contains(value)) return state;
        return state.setValue(property,property.getValueClass().cast(value));
    }
}
