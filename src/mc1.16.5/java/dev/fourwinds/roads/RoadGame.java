package dev.fourwinds.roads;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;

public final class RoadGame {
    public static MutableComponent translated(String key, Object... args) { return new TranslatableComponent(key, args); }
    public static MutableComponent literal(String text) { return new TextComponent(text); }
    public static String translationKey(Component text) {
        return text instanceof TranslatableComponent
                ? ((TranslatableComponent)text).getKey() : "";
    }
}
