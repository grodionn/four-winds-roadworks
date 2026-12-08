package dev.fourwinds.roads;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * QA: real claims for {@link RammerCheck}, made with a claim mod's own server API through reflection, so nothing of
 * ours depends on it. {@code -Dfourwinds.rammerCheck.claims=opac} (Open Parties and Claims) or {@code flan} (Flan).
 */
final class RammerClaims {
    static final String MOD = System.getProperty("fourwinds.rammerCheck.claims");
    /** Who a claim belongs to: a player who is not the walker, the server (an admin claim), or the walker itself. */
    static final String OTHER = "another player", SERVER = "the server", SELF = "the walker";
    private static final UUID SOMEONE = UUID.fromString("5d1f3a6e-0c2b-4f7e-9a51-7b3c2d8e9f10");
    private static int[] lastBox;
    private static Object lastFlanClaim;

    private RammerClaims() {}

    /** Claims the blocks from x0, z0 to x1, z1 for {@code owner}; returns what was claimed: min x, min z, max x, max z. */
    static int[] claim(ServerLevel level, String owner, UUID walker, int x0, int z0, int x1, int z1) throws ReflectiveOperationException {
        UUID id = owner.equals(SELF) ? walker : owner.equals(SERVER) ? null : SOMEONE;
        switch (MOD) {
            case "opac" -> {
                lastBox = new int[]{x0 >> 4 << 4, z0 >> 4 << 4, (x1 >> 4 << 4) + 15, (z1 >> 4 << 4) + 15};
                opacClaim(level, id == null ? new UUID(0, 0) : id);   // PlayerConfig.SERVER_CLAIM_UUID
            }
            case "flan" -> {
                // ClaimStorage.get(level).createAdminClaim(from, to, level, false), then transferOwner(claim, owner)
                int bottom = level.getMinBuildHeight();
                lastBox = new int[]{x0, z0, x1, z1};
                lastFlanClaim = flanStorage().getMethod("createAdminClaim", BlockPos.class, BlockPos.class, ServerLevel.class, boolean.class)
                        .invoke(flan(level), new BlockPos(x0, bottom + 20, z0), new BlockPos(x1, bottom, z1), level, false);
                if (lastFlanClaim == null) throw new IllegalStateException("Flan refused the claim");
                if (id != null) flanGive(level, id);
            }
            default -> throw new IllegalArgumentException("no claim mod " + MOD);
        }
        return lastBox.clone();
    }

    /** Gives the last claim to another owner. */
    static void giveTo(ServerLevel level, UUID id) throws ReflectiveOperationException {
        if (MOD.equals("opac")) opacClaim(level, id); else flanGive(level, id);
    }

    // OpenPACServerAPI.get(server).getServerClaimsManager().claim(dimension, owner, sub-config -1 (main), x, z, false)
    // for every chunk of the box; a chunk claimed already changes hands.
    private static void opacClaim(ServerLevel level, UUID who) throws ReflectiveOperationException {
        Class<?> api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
        Object server = api.getMethod("get", MinecraftServer.class).invoke(null, level.getServer());
        Object claims = api.getMethod("getServerClaimsManager").invoke(server);
        Method claim = Class.forName("xaero.pac.common.server.claims.api.IServerClaimsManagerAPI")
                .getMethod("claim", ResourceLocation.class, UUID.class, int.class, int.class, int.class, boolean.class);
        for (int cx = lastBox[0] >> 4; cx <= lastBox[2] >> 4; cx++) for (int cz = lastBox[1] >> 4; cz <= lastBox[3] >> 4; cz++) {
            if (claim.invoke(claims, level.dimension().location(), who, -1, cx, cz, false) == null) throw new IllegalStateException("claims are off");
        }
    }

    private static Class<?> flanStorage() throws ClassNotFoundException { return Class.forName("io.github.flemmli97.flan.claim.ClaimStorage"); }

    private static Object flan(ServerLevel level) throws ReflectiveOperationException {
        return flanStorage().getMethod("get", ServerLevel.class).invoke(null, level);
    }

    private static void flanGive(ServerLevel level, UUID id) throws ReflectiveOperationException {
        flanStorage().getMethod("transferOwner", Class.forName("io.github.flemmli97.flan.claim.Claim"), UUID.class)
                .invoke(flan(level), lastFlanClaim, id);
    }
}
