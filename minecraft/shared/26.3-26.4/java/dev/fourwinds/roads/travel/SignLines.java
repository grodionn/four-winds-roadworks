package dev.fourwinds.roads.travel;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;

final class SignLines {
    private SignLines() {}

    static Component structure(String key, Component type) {
        return Component.translatableWithFallback(key, "%s", type);
    }

    static Component line(SignBlockEntity sign, int i) {
        return sign.getText(SignTextSlot.FRONT).getMessages(false).get(i);
    }

    /** Wax the sign so interacting with a waypost doesn't open the text editor. */
    static void write(SignBlockEntity sign, List<Component> lines) {
        var text = sign.getText(SignTextSlot.FRONT);
        sign.setText(new SignText(lines, lines, text.getColor(), text.hasGlowingText()), SignTextSlot.FRONT);
        sign.setWaxed(true);
    }
}
