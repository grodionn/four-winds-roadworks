package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.*;

/** One tile of road: the route it belongs to, where it lies in the carriageway, and how it is carried. */
record RoadCell(Point p,Route route,int t,int offset,int width,boolean edgeTile,int y,int rise,RoadTerrain.RoadColumn ground,
                boolean bridge,boolean junction,boolean arcade,boolean streetVerge,BridgeSurvey.Span span) {
    /** True on a bridge or a viaduct. */
    boolean raised() { return bridge || arcade; }

    boolean parapet() { return raised() && edgeTile && !junction && (width>=4 || offset<0); }

    /** Room kept open above a road that runs below standing water, or 0 where it lies open to the sky. */
    int headroom() { return !raised() && ground.water() && ground.y()>y?RoadTerrain.TUNNEL_HEIGHT:0; }

    /** The tile that belongs at a point, or null where nothing is built. */
    static RoadCell plan(RoadTerrain terrain,List<Route> routes,Point p) {
        Route selected=null;
        BridgeSurvey.Span span=null;
        int bestDepth=Integer.MIN_VALUE, hits = 0, selectedOffset = 0;
        boolean arcade=false;
        int bestStructure=-1, bestRank=-1;
        for (Route route:routes) {
            int t=route.along(p);
            if (!route.contains(t) || !route.mayReach(p,4)) continue;
            var survey=terrain.survey(route);
            var crossing=survey.built(t);
            if (crossing!=null || survey.surveyedWet(t)) {
                // Test the wet row itself, including when this tile is its landward abutment.
                int river=survey.span(t)!=null || survey.surveyedWet(t)?t:survey.span(t-1)!=null?t-1:t+1;
                if (!survey.reachesLand(river)) {
                    if (survey.span(t)!=null || survey.surveyedWet(t) || terrain.column(p).water()) continue;
                    crossing=null;
                }
            }
            int off=survey.offset(p);
            if (Math.abs(off) > 4) continue;
            boolean elevated=crossing==null && survey.viaduct(t)!=null;
            int remaining = crossing!=null || elevated?survey.deckDepth(t,off):terrain.finish.depth(route,t,off);
            if (remaining<0 && route.width()<5 && survey.landingTrack(t,off)) remaining=0;
            if (remaining < 0) continue;
            hits++;
            // A side lane can open the parapet, but the main deck continues through the turning.
            int structure=crossing!=null?(crossing.timber()?2:3):elevated?1:0;
            // With road styles on, an imperial highway keeps every tile it covers, so a lane running along it does not
            // break its paving.
            int rank=terrain.finish.styled && terrain.finish.rows(route).imperial?1:0;
            if (structure>bestStructure || structure==bestStructure && (rank>bestRank || rank==bestRank && remaining>bestDepth)) {
                bestStructure=structure; bestRank=rank; bestDepth=remaining; selected=route; selectedOffset=off; span=crossing; arcade=elevated;
            }
        }
        if (selected == null) return null;
        int t=selected.along(p);
        var survey=terrain.survey(selected);
        var ground=terrain.column(p);
        // A viaduct on a dry coastal ledge still needs its seaward wheel track and parapet.
        // The surveyed centre below must remain on land.
        if (!ground.valid() || span==null && !arcade && ground.sea()) return null;
        if (span==null && terrain.column(survey.point(t,0)).sea()) return null;
        int y=survey.grade(t);
        boolean bridge=span!=null;
        if (y < RoadGame.minY(terrain.level) + 1 || y + 6 >= RoadGame.maxY(terrain.level)) return null;
        boolean tunnel=ground.water() && ground.y()>y;
        int bottom=tunnel?y-1:Math.min(y-2,ground.y()),top=tunnel?y+RoadTerrain.TUNNEL_HEIGHT+1:Math.max(y+6,ground.y());
        // Taiga street templates include unbuilt grass banks on both sides of the actual village path.
        boolean naturalBank=ground.state().is(Blocks.GRASS_BLOCK) || ground.state().is(Blocks.PODZOL);
        boolean streetVerge=(bridge || arcade) && terrain.openStreetVerge(p,ground,y);
        if ((ground.state().is(Blocks.DIRT_PATH) && !tunnel || terrain.protectedAt(p,bottom,top,selected.entersStreet(t),
                naturalBank || streetVerge || tunnel && ground.y()>=top+1))
                && !terrain.crossesAboveStreet(p,bottom,y)) return null;
        int rise = 0;
        if (hits == 1) {
            int next=survey.grade(t+1),prev=survey.grade(t-1);
            // Place a stair in the higher floor tile, with its low half facing the approach.
            if (prev < y && next >= y) rise = 1;
            else if (next < y && prev >= y) rise = -1;
            // Let the outer wheel track and grass meet the downhill verge at its own level. Paving stays level.
            if (!bridge && !arcade && prev==y && next==y && selected.width()>=4 && bestDepth==0
                    && terrain.finish.quality(selected,t)<PAVED*FADE
                    && ground.y()==y-1 && !ground.water() && RoadBlocks.softVerge(ground.state())) y--;
        }
        int width=bridge && !span.timber() ? 5 : bridge || arcade ? selected.width() : survey.width(t);
        return new RoadCell(p, selected, t, selectedOffset, width,bestDepth==0,
                y, rise, ground, bridge, hits > 1,arcade,streetVerge,span);
    }
}
