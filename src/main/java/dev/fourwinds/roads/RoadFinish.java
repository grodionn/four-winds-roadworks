package dev.fourwinds.roads;

import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The finish of each route, row by row. A stone deck or a crossroads sets a standard that falls by
 * one grade every FADE blocks, so dressed stone gives way to setts, gravel and then a trodden lane. A lane
 * leaving a stone deck keeps the deck's width for a few rows before it narrows. The rows themselves are
 * surveyed once per route in {@link RouteSurvey}; this reads them for the tiles of one chunk.
 */
final class RoadFinish {
    private final RoadTerrain terrain;

    RoadFinish(RoadTerrain terrain) { this.terrain=terrain; }

    private RouteSurvey row(Route route) { return terrain.survey(route); }

    int level(Route route,int t,int offset) {
        return finishLevel(row(route).quality(t),field(salt(route),t,offset,7,3));
    }

    /** Depth inside the carriageway. On a diagonal row the road also covers the step toward its neighbours. */
    int depth(Route route,int t,int offset) {
        var survey=row(route);
        int depth=laneDepth(survey,t,offset);
        // A country road is trodden a block wider here and there, so its edges never run ruler-straight.
        if (depth==-1 && survey.quality(t)<PAVED*FADE && field(salt(route)+211,t,Integer.signum(offset),11,2)>70) return 0;
        return depth;
    }

    int edge(Route route,int t,int side) {
        int offset=0;
        while (depth(route,t,offset+side)>=0) offset+=side;
        return offset;
    }

    /** The edge of the carriageway itself, without the odd worn block at the verge. Field boundaries follow this line. */
    int laneEdge(Route route,int t,int side) {
        var survey=row(route);
        int offset=0;
        while (laneDepth(survey,t,offset+side)>=0) offset+=side;
        return offset;
    }

    private static int laneDepth(RouteSurvey survey,int t,int offset) {
        return BridgeAlignment.deckDepth(survey.width(t),offset,survey.center(t-1),survey.center(t),survey.center(t+1));
    }

    private long salt(Route route) {
        return terrain.level.getSeed()^(route.route()*0x9e3779b97f4a7c15L)^(route.eastWest()?30011L:50021L);
    }
}
