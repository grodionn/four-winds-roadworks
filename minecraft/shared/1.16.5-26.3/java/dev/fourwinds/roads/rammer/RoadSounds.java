package dev.fourwinds.roads.rammer;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public final class RoadSounds {
    private RoadSounds() {}

    static void pave(Level level, BlockPos pos, BlockState state) {
        var sound = state.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, 0.5f * sound.getVolume(),
                0.8f * sound.getPitch());
    }

    public static void place(Level level, BlockPos pos, BlockState state) {
        level.playSound(null, pos, state.getSoundType().getPlaceSound(), SoundSource.BLOCKS, 1, 0.8f);
    }

    public static void turn(Level level, BlockPos pos, BlockState state) {
        level.playSound(null, pos, state.getSoundType().getHitSound(), SoundSource.BLOCKS, 0.8f, 1.2f);
    }

    public static void swing(Level level, BlockPos pos, float volume, float pitch) {
        double x = pos.getX() + 0.5, y = pos.getY() + 0.9, z = pos.getZ() + 0.5;
        level.playLocalSound(x, y, z, SoundEvents.WOOD_HIT, SoundSource.BLOCKS, volume, pitch, false);
        level.playLocalSound(x, y, z, SoundEvents.CHAIN_HIT, SoundSource.BLOCKS, volume * 0.6f, pitch, false);
    }
}
