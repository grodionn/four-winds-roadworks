package dev.fourwinds.roads.client;

/** Carry the extracted arm positions into drawing without rereading the sign. */
public interface WaypostState {
    WaypostRenderer.Drawn fourwinds$waypost();
    void fourwinds$setWaypost(WaypostRenderer.Drawn waypost);
}
