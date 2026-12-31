package dev.fourwinds.roads.rammer;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.serialization.Codec;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.world.Container;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;

final class ToolVersion {
    private ToolVersion() {}

    static GameRule<Boolean> rule(boolean value) {
        return new GameRule<>(GameRuleCategory.MISC, GameRuleType.BOOL, BoolArgumentType.bool(),
                GameRuleTypeVisitor::visitBoolean, Codec.BOOL, enabled -> enabled ? 1 : 0, value, FeatureFlagSet.of());
    }

    static SoundType sound(boolean paved) {
        return paved ? SoundType.STONE : SoundType.GRAVEL;
    }

    static boolean operator(CommandSourceStack source) {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source);
    }

    static Slot slot(Container inventory, int index) { return new Slot(inventory, index, 0, 0); }
}
