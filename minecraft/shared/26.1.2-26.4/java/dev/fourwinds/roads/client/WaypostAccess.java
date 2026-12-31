package dev.fourwinds.roads.client;

import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class WaypostAccess {
    private WaypostAccess() {}

    static Component line(SignBlockEntity sign, int i) { return ClientVersion.line(sign, i); }
}
