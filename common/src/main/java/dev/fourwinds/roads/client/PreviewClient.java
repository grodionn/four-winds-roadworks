package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.Minecraft;

/** {@link WorldPreview} opens this screen from the paused server thread. */
public final class PreviewClient {
    private PreviewClient() {}

    /** The vanilla screen keeps receiving spawn progress while the editor covers it. */
    public interface LoadProgress {
        int fourwinds$creationPercent();
    }

    public static void open(WorldPreview.Session session) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            // The close request can arrive before the server publishes its preview.
            if (!mc.isRunning()) WorldPreview.clientStopping();
            else if (!session.decision.isDone()) SettingsGui.show(mc, new PreviewScreen(session));
        });
    }
}
