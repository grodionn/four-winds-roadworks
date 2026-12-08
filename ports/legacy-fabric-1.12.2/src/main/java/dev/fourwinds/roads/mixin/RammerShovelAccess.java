package dev.fourwinds.roads.mixin;

import java.util.Set;
import net.minecraft.block.Block;
import net.minecraft.item.ShovelItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The blocks a shovel digs fast. */
@Mixin(ShovelItem.class)
public interface RammerShovelAccess {
    @Accessor("EFFECTIVE_BLOCKS") static Set<Block> fourwinds$effective() { throw new AssertionError(); }
}
