package dev.fourwinds.roads;

import java.util.List;
import java.util.UUID;

/**
 * What the rammers ({@link RoadLaying}, {@link Paving}) need from one Minecraft version and loader, so that the rammer
 * code itself is written once for 1.16.5 and 1.12.2, whose names differ (Mojang's on 1.16.5, MCP's on Forge 1.12.2,
 * Legacy Yarn on Legacy Fabric 1.12.2). It is what {@code ToolApi} and {@code ToolLoader} are on the newer versions.
 *
 * <p>{@code W} is a world, {@code P} a player, {@code S} a block state, {@code G} the ground a block of road was made
 * from (a block on 1.16.5, a block with its metadata on 1.12.2), {@code I} an item stack and {@code K} a kind of item
 * a paving pack holds. Positions are whole block coordinates.
 */
abstract class RammerPlatform<W, P, S, G, I, K> {
    /** What {@link #place} did. */
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;

    // ---- the server and its players ----------------------------------------------------------------------

    abstract List<P> players(Object server);
    abstract double tickMillis(Object server);

    abstract UUID uuid(P player);
    abstract W level(P player);
    abstract boolean removed(P player);
    /** The rammer at work in the player's main hand, else in the other hand, or null. */
    abstract I workingRammer(P player);
    abstract RoadGrade rammerGrade(I rammer);
    /**
     * The player walks on the ground and may build: not riding anything but a creature, not a spectator, not in
     * adventure mode, not gliding, not flying above the ground, not in water or lava.
     */
    abstract boolean onFoot(P player);
    /** Where the player, or the creature they ride, is. */
    abstract double x(P player);
    abstract double y(P player);
    abstract double z(P player);
    abstract float yaw(P player);
    /** Spawn protection and the world border. */
    abstract boolean mayInteract(W level, P player, int x, int y, int z);
    /** A message above the hotbar. */
    abstract void tell(P player, String key);
    /** Creative mode: nothing is used up and nothing is given. */
    abstract boolean infinite(P player);
    abstract String name(P player);
    abstract void exhaust(P player, float amount);
    /** Into the inventory, or on the ground beside the player when it is full. */
    abstract void give(P player, I stack);
    abstract List<I> mainItems(P player);
    abstract List<I> offhand(P player);

    // ---- the world ----------------------------------------------------------------------------------------

    abstract boolean loaded(W level, int x, int z);
    abstract S state(W level, int x, int y, int z);
    abstract boolean air(S state);
    abstract boolean fluid(S state);
    /** Grass, flowers, ferns, snow and the like: broken to make way for the road. */
    abstract boolean clearable(S state);
    abstract boolean logs(S state);
    abstract boolean leaves(S state);
    /** The block has a collision shape. */
    abstract boolean collides(W level, int x, int y, int z, S state);
    /** The top of the block's collision shape, 0 to 1.5. */
    abstract double collisionTop(W level, int x, int y, int z, S state);
    /** The top of the block's outline. */
    abstract double shapeTop(W level, int x, int y, int z, S state);
    /** Ground this grade may dig out, bank up with, or turn into road ({@code RoadGround} on the newer versions). */
    abstract boolean workable(S state, RoadGrade grade);
    /** The floor of a road this mod generated: an existing road, left as it is. */
    abstract boolean generatedRoad(W level, int x, int y, int z);
    /** The grade of a block of road a rammer laid, or null. */
    abstract RoadGrade roadGrade(S state);
    /** A half block of road. */
    abstract boolean roadHalf(S state);
    /** The ground an ordinary block is: itself. */
    abstract G groundOf(S state);
    /** The ground kept for the block of road here, or null ({@code RoadBases}). */
    abstract G keptGround(W level, int x, int y, int z);
    abstract void keepGround(W level, int x, int y, int z, G ground);
    /** No ground recorded, or a ground whose mod was removed. */
    abstract boolean noGround(G ground);
    abstract S roadState(RoadGrade grade, boolean half, boolean edge, int look);
    abstract S groundState(G ground);
    /** The earth a player in creative mode banks with. */
    abstract G dirt();
    /**
     * Sets a block as the player placing it would, asking the loader (claim mods, block loggers); {@code sameShape}
     * tells only the clients, for a full block that stays a full block. {@link #PLACED}, {@link #NOT_SET} or
     * {@link #REFUSED}, with the old block put back.
     */
    abstract int place(W level, P player, int x, int y, int z, S state, boolean sameShape);
    /** The player may break this block by hand here, asked of the loader. */
    abstract boolean mayBreak(W level, P player, int x, int y, int z, S state);
    /** Breaks a plant as the player would, with its drops. */
    abstract void destroy(W level, P player, int x, int y, int z);
    /** Digs a block out: its drops as the player with this tool would have them, the block gone with its dust. */
    abstract List<I> dig(W level, P player, int x, int y, int z, S state, I tool);
    /** Water or another fluid next to this block, or above it. */
    abstract boolean wetBeside(W level, int x, int y, int z);
    /** A living creature in the column from {@code y0} up to {@code y1}. */
    abstract boolean creatureIn(W level, int x, int y0, int z, int y1);
    /** A little dust where the road was laid, and the sound of it when {@code sound}. */
    abstract void show(W level, int x, int y, int z, S state, boolean sound);
    abstract long time(W level);
    abstract long seed(W level);
    /** The dimension's id, for the log. */
    abstract String dimension(W level);

    // ---- items ----------------------------------------------------------------------------------------------

    abstract boolean empty(I stack);
    abstract int count(I stack);
    abstract void shrink(I stack, int amount);
    /** The ground a block from the inventory would be, when a bank of this grade may use it, or null. */
    abstract G earth(I stack, RoadGrade grade);
    /** Wears the rammer by {@code amount}, as every tool wears; {@code broken} when it breaks. */
    abstract void wear(I rammer, int amount, W level, P player, Runnable broken);

    // ---- paving and the pack ----------------------------------------------------------------------------

    /** Paving for this grade ({@code fourwindsroadworks:paving/<grade>} on the newer versions). */
    abstract boolean isPaving(I stack, RoadGrade grade);
    abstract boolean kindIsPaving(K kind, RoadGrade grade);
    abstract boolean isPack(I stack);
    /** Goes into a pack ({@code fourwindsroadworks:paving_pack}), before {@link #plain}. */
    abstract boolean packable(I stack);
    /** Nothing named, enchanted or otherwise changed. */
    abstract boolean plain(I stack);
    abstract K kind(I stack);
    abstract I stack(K kind, int count);
    abstract int maxStack(K kind);
    abstract Paving.Contents<K> contents(I pack);
    abstract void setContents(I pack, Paving.Contents<K> contents);
}
