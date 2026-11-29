package dev.fourwinds.roads;

import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The finish of each route, row by row. A stone deck, a bore or a crossroads sets a standard that falls by
 * one grade every FADE blocks, so dressed stone gives way to setts, gravel and then a trodden lane. A lane
 * leaving a stone deck keeps the deck's width for a few rows before it narrows. The rows themselves are
 * surveyed once per route in {@link RouteSurvey}; this reads them for the tiles of one chunk.
 */
final class RoadFinish {
    private final RoadTerrain terrain;

    RoadFinish(RoadTerrain terrain) { this.terrain=terrain; }

    private RouteSurvey row(Path path) { return terrain.survey(path); }

    int quality(Path path,int t) { return row(path).quality(t); }
    int width(Path path,int t) { return row(path).width(t); }

    /** The stone of the deck that sets this row's finish, or null where the local materials apply. */
    RoadMaterials palette(Path path,int t) { return row(path).palette(t); }

    int level(Path path,int t,int offset) {
        return finishLevel(quality(path,t),field(salt(path),t,offset,7,3));
    }

    /** Depth inside the carriageway. On a diagonal row the road also covers the step toward its neighbours. */
    int depth(Path path,int t,int offset) {
        var survey=row(path);
        if (survey.covered(t)) return RoadLayout.depth(path.width(),offset);
        int depth=BridgeAlignment.deckDepth(survey.width(t),offset,survey.center(t-1),survey.center(t),survey.center(t+1));
        // A country road is trodden a block wider here and there, so its edges never run ruler-straight.
        if (depth==-1 && survey.quality(t)<PAVED*FADE && field(salt(path)+211,t,Integer.signum(offset),11,2)>70) return 0;
        return depth;
    }

    int edge(Path path,int t,int side) {
        int offset=0;
        while (depth(path,t,offset+side)>=0) offset+=side;
        return offset;
    }

    /** The edge of the carriageway itself, without the odd worn block at the verge. Field boundaries follow this line. */
    int laneEdge(Path path,int t,int side) {
        var survey=row(path);
        if (survey.covered(t)) return RoadLayout.edge(path.width(),side);
        int offset=0;
        while (BridgeAlignment.deckDepth(survey.width(t),offset+side,survey.center(t-1),survey.center(t),survey.center(t+1))>=0) offset+=side;
        return offset;
    }

    boolean covered(Path path,int t) { return row(path).covered(t); }

    /** True where a bridge, bore or crossroads has raised this row above the route's own standard. */
    boolean anchored(Path path,int t) { return row(path).anchored(t); }

    private long salt(Path path) {
        return terrain.level.getSeed()^(path.route()*0x9e3779b97f4a7c15L)^(path.eastWest()?30011L:50021L);
    }
}
