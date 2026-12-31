package dev.fourwinds.roads.rammer;

import com.mojang.serialization.Codec;
import dev.fourwinds.roads.config.CommandAccess;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;

final class ToolVersion {
    private ToolVersion() {}

    static GameRule<Boolean> rule(boolean value) {
        return new GameRule<>(GameRuleCategory.MISC, GameRuleType.BOOL, BooleanArgument.INSTANCE,
                GameRuleTypeVisitor::visitBoolean, Codec.BOOL, enabled -> enabled ? 1 : 0, value, FeatureFlagSet.of());
    }

    static ResourceKey<BlockSoundSet> sound(boolean paved) {
        return paved ? BlockSoundSets.STONE : BlockSoundSets.GRAVEL;
    }

    static boolean operator(CommandSourceStack source) {
        return CommandAccess.OPERATOR.test(source);
    }

    static Slot slot(Container inventory, int index) {
        return new Slot(inventory, index, 0, 0, Slot.Section.INVENTORY);
    }
}
