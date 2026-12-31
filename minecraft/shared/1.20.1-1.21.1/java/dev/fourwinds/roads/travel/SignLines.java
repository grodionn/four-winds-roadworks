package dev.fourwinds.roads.travel;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class SignLines {
    private SignLines() {}

    static Component structure(String key, Component type) {
        return Component.translatableWithFallback(key, "%s", type);
    }

    static Component line(SignBlockEntity sign, int i) { return sign.getText(true).getMessage(i, false); }

    /** Wax the sign so interacting with a waypost doesn't open the text editor. */
    static void write(SignBlockEntity sign, List<Component> lines) {
        var text = sign.getText(true);
        for (int i = 0; i < 4; i++)
            text = text.setMessage(i, lines.get(i));
        sign.setText(text, true);
        sign.setWaxed(true);
    }
}
