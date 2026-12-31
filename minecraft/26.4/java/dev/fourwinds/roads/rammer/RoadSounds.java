package dev.fourwinds.roads.rammer;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockState;

public final class RoadSounds {
    private RoadSounds() {}

    static void pave(Level level, BlockPos pos, BlockState state) {
        var sounds = state.getSounds(level);
        sounds.placeSound().ifPresent(sound -> level.playSound(null, pos, sound.value(), SoundSource.BLOCKS,
                0.5f * sounds.volume(), 0.8f * sounds.pitch()));
    }

    public static void place(Level level, BlockPos pos, BlockState state) {
        state.getSounds(level).placeSound()
                .ifPresent(sound -> level.playSound(null, pos, sound.value(), SoundSource.BLOCKS, 1, 0.8f));
    }

    public static void turn(Level level, BlockPos pos, BlockState state) {
        state.getSounds(level).hitSound()
                .ifPresent(sound -> level.playSound(null, pos, sound.value(), SoundSource.BLOCKS, 0.8f, 1.2f));
    }

    public static void swing(Level level, BlockPos pos, float volume, float pitch) {
        double x = pos.getX() + 0.5, y = pos.getY() + 0.9, z = pos.getZ() + 0.5;
        var registry = level.registryAccess();
        registry.get(BlockSoundSets.WOOD).flatMap(set -> set.value().hitSound()).ifPresent(sound ->
                level.playLocalSound(x, y, z, sound.value(), SoundSource.BLOCKS, volume, pitch, false));
        registry.get(BlockSoundSets.CHAIN).flatMap(set -> set.value().hitSound()).ifPresent(sound ->
                level.playLocalSound(x, y, z, sound.value(), SoundSource.BLOCKS, volume * 0.6f, pitch, false));
    }
}
