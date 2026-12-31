package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.RoadGame;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class SignLines {
    private SignLines() {}

    static Component structure(String key, Component type) {
        // These versions cannot store a fallback format in a translatable component.
        return net.minecraft.locale.Language.getInstance().has(key) ? RoadGame.translated(key) : type;
    }

    static Component line(SignBlockEntity sign, int i) { return sign.getMessage(i, false); }

    static void write(SignBlockEntity sign, List<Component> lines) {
        for (int i = 0; i < 4; i++) sign.setMessage(i, lines.get(i));
        sign.setEditable(false);
    }
}
