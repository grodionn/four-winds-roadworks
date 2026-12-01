package dev.fourwinds.roads.client;

/** The waypost a sign's render state carries from extraction to drawing; added to the state by a mixin. */
public interface WaypostState {
    WaypostRenderer.Waypost fourwinds$waypost();
    void fourwinds$setWaypost(WaypostRenderer.Waypost waypost);
}
