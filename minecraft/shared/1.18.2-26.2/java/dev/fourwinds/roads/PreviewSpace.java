package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.network.HeightMemo;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Private to one preview jigsaw placer. Its inner rooms each have their own free space. */
public final class PreviewSpace {
    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");
    private final IdentityHashMap<VoxelShape, Room> rooms = new IdentityHashMap<>();
    private VoxelShape accepted;

    public static PreviewSpace begin() { return HeightMemo.previewing() ? new PreviewSpace() : null; }

    // With the standard SinglePoolElement settings the palette is chosen from
    // the block position. The origin is fixed for every trial rotation. Keep
    // the transformed connectors in their original order, before the game's
    // shuffle and priority sort. No selection or placement random is consumed.
    private record Key(StructureTemplate template, Rotation rotation) {}

    static final class Templates {
        private final Cache<Key, StructureBlockInfo[]> connectors = CacheBuilder.newBuilder().maximumSize(2048).build();
    }

    /**
     * Use {@code find} for the vanilla lookup. Copy cached connectors into the concrete list type expected by
     * the caller before it shuffles them.
     */
    public static <L extends List<StructureBlockInfo>> L connectors(StructureTemplate template, BlockPos at,
            StructurePlaceSettings settings, Block block, boolean transform, Supplier<L> find,
            Function<List<StructureBlockInfo>, L> copy) {
        var cache = PreviewNoise.current;
        if (at != BlockPos.ZERO || !transform || block != Blocks.JIGSAW || cache == null || !HeightMemo.previewing()
                || template.getClass() != StructureTemplate.class || settings.getBoundingBox() != null
                || settings.getMirror() != net.minecraft.world.level.block.Mirror.NONE
                || settings.getRotationPivot() != BlockPos.ZERO)
            return find.get();
        var key = new Key(template, settings.getRotation());
        var source = Caches.once(cache.templates.connectors, key,
                () -> find.get().toArray(StructureBlockInfo[]::new));
        var ports = copy.apply(java.util.Arrays.asList(source));
        if (CHECK && !same(ports, find.get()))
            throw new AssertionError("Preview jigsaw rotation changed");
        return ports;
    }

    // A terminal house often has just its one entrance. The game's
    // Fisher-Yates loop consumes no random numbers for zero or one item.
    // For two or more, always let it shuffle and sort the connectors.
    private record Fixed(List<?> ports) {}

    private final IdentityHashMap<StructurePoolElement, Fixed[]> fixed = new IdentityHashMap<>();

    public List<?> trial(StructurePoolElement piece, BlockPos at, Rotation rotation, Supplier<List<?>> shuffled) {
        if (at != BlockPos.ZERO || !single(piece)) return shuffled.get();
        var rotations = fixed.computeIfAbsent(piece, k -> new Fixed[4]);
        int i = rotation.ordinal();
        if (rotations[i] == null) {
            var ports = shuffled.get();
            rotations[i] = new Fixed(ports.size() <= 1 ? List.copyOf(ports) : null);
            return ports;
        }
        var ports = rotations[i].ports();
        if (ports == null) return shuffled.get();
        if (CHECK && !same(ports, shuffled.get()))
            throw new AssertionError("Preview jigsaw entrance changed");
        return ports;
    }

    // Older connectors lack value equality. Compare their positions, block states and data.
    private static boolean same(List<?> ours, List<?> game) { return ours.toString().equals(game.toString()); }

    private static boolean single(StructurePoolElement piece) {
        return piece.getClass() == SinglePoolElement.class || piece.getClass() == LegacySinglePoolElement.class;
    }

    private final IdentityHashMap<StructurePoolElement, BoundingBox[]> bounds = new IdentityHashMap<>();
    private final IdentityHashMap<BoundingBox, java.util.OptionalInt> extensions = new IdentityHashMap<>();
    private BoundingBox trial;

    public BoundingBox bounds(StructurePoolElement piece, BlockPos at, Rotation rotation,
            Function<BlockPos, BoundingBox> placed) {
        trial = null;
        if (!single(piece)) return placed.apply(at);
        var rotations = bounds.computeIfAbsent(piece, k -> new BoundingBox[4]);
        int i = rotation.ordinal();
        var box = rotations[i];
        if (box == null) rotations[i] = box = placed.apply(BlockPos.ZERO);
        // The placer only reads the origin box. It moves a fresh copy for the trial.
        var result = at == BlockPos.ZERO ? box : box.moved(at.getX(), at.getY(), at.getZ());
        if (CHECK && !placed.apply(at).equals(result))
            throw new AssertionError("Preview jigsaw box changed at " + at);
        if (at == BlockPos.ZERO) trial = box;
        return result;
    }

    // The expansion check maps each inner connector to the maximum height
    // of its pools. A shuffling of those same connectors cannot change max.
    // Each origin box identifies one element and rotation. Pool aliases
    // belong to this placer, so never share these heights between villages.
    public java.util.OptionalInt expansion(java.util.stream.IntStream sizes) {
        var key = trial;
        trial = null;
        if (key == null) return sizes.max();
        var known = extensions.get(key);
        if (known == null) {
            known = sizes.max();
            extensions.put(key, known);
        } else if (CHECK && !known.equals(sizes.max())) {
            throw new AssertionError("Preview jigsaw expansion changed");
        }
        return known;
    }

    private static final class Room {
        final ArrayList<AABB> occupied = new ArrayList<>();
        VoxelShape reference;
    }

    // A candidate is inside (free minus all previously placed boxes) exactly when
    // it fits the initial shape and overlaps none of the boxes. The vanilla probe
    // is inset by 1/4 of a block, well outside the voxel merger's tolerance.
    public boolean blocked(VoxelShape free, VoxelShape probe, BooleanOp op) {
        accepted = null;
        var room = rooms.get(free);
        if (op != BooleanOp.ONLY_SECOND || probe.isEmpty())
            return Shapes.joinIsNotEmpty(materialize(free, room), probe, op);
        boolean blocked = Shapes.joinIsNotEmpty(free, probe, op);
        if (room != null) {
            if (!blocked) {
                var box = probe.bounds();
                for (var placed : room.occupied)
                    if (placed.intersects(box)) {
                        blocked = true;
                        break;
                    }
            }
            if (CHECK && blocked != Shapes.joinIsNotEmpty(room.reference, probe, op))
                throw new AssertionError("Preview jigsaw mismatch at " + probe.bounds());
        }
        if (!blocked) accepted = free;
        return blocked;
    }

    public VoxelShape subtract(VoxelShape free, VoxelShape piece, BooleanOp op) {
        var room = rooms.get(free);
        boolean paired = free == accepted;
        accepted = null;
        if (!paired || op != BooleanOp.ONLY_FIRST || piece.isEmpty())
            return Shapes.joinUnoptimized(materialize(free, room), piece, op);
        if (room == null) {
            // The first actual subtraction gives this room its own identity even if two
            // original shapes were the same singleton. Nothing escapes the placer.
            var initial = Shapes.joinUnoptimized(free, piece, op);
            if (initial == free || initial.isEmpty()) return initial;
            room = new Room();
            if (CHECK) room.reference = initial;
            rooms.put(initial, room);
            return initial;
        }
        room.occupied.add(piece.bounds());
        if (CHECK) room.reference = Shapes.joinUnoptimized(room.reference, piece, op);
        return free;
    }

    private static VoxelShape materialize(VoxelShape free, Room room) {
        if (room != null)
            for (var box : room.occupied)
                free = Shapes.joinUnoptimized(free, Shapes.create(box), BooleanOp.ONLY_FIRST);
        return free;
    }
}
