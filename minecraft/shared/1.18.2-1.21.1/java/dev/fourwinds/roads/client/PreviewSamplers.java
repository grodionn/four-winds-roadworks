package dev.fourwinds.roads.client;

/** Only touched on the render thread while drawing the editor GUI. */
public final class PreviewSamplers {
    private PreviewSamplers() {}
    static boolean drawing;

    public static boolean active() { return drawing; }
}
