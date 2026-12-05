package dev.fourwinds.roads;

import dev.fourwinds.roads.Places.Hub;
import dev.fourwinds.roads.Places.Kind;
import dev.fourwinds.roads.Places.Layout;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/** Plans the road between two places: where it leaves and arrives, its width, and the legs it is laid in. */
final class LinkPlanner {
    // Every eight blocks passed beside a building cost as much as this many blocks of level road.
    private static final int NEAR_BUILDINGS=480;
    private final RoadNetwork network;
    private final Places places;
    private final GroundSurvey ground;
    private final int floor,sea;

    LinkPlanner(RoadNetwork network,int floor,int sea) {
        this.network=network;
        this.floor=floor;
        this.sea=sea;
        places=network.places;
        ground=network.ground;
    }

    /**
     * The legs of the road from one place to another, or none when no sensible road exists. Where two legs meet, the
     * road simply bends: no sign, gate or stop is put there.
     */
    List<Route> plan(Hub a,Hub b) {
        // A side road is laid from its own end toward the crossroads, so it can stop where it meets a trunk road.
        if (a.kind()==Kind.WAYPOINT && b.kind()!=Kind.WAYPOINT) { var swap=a; a=b; b=swap; }
        var trunks=b.kind()==Kind.WAYPOINT && a.kind()!=Kind.WAYPOINT?network.trunks(b):List.<Route>of();
        return plan(a,b,trunks,Line.ORDINARY);
    }

    /**
     * A mountain road between two places the ordinary planner could not join: it may climb the slope in zigzags
     * ({@link Switchbacks}). Never wider than a lane. It may also end where it first meets one of {@code roads}.
     */
    List<Route> climb(Hub a,Hub b,List<Route> roads) {
        if (a.kind()==Kind.WAYPOINT && b.kind()!=Kind.WAYPOINT) { var swap=a; a=b; b=swap; }
        var trunks=new ArrayList<Route>(b.kind()==Kind.WAYPOINT && a.kind()!=Kind.WAYPOINT?network.trunks(b):List.of());
        trunks.addAll(roads);
        return plan(a,b,trunks,Line.CLIMB);
    }

    /**
     * A forgotten road from ruins to a settlement: an old track that ends where it first meets one of {@code roads},
     * or at the settlement itself. Its head is the ruins ({@link Route.End#RUIN}).
     */
    List<Route> forgotten(Hub ruin,Hub home,List<Route> roads) {
        return plan(ruin,home,roads,Line.FORGOTTEN);
    }

    /**
     * A road on from a place the ordinary network leaves at a dead end, toward another place: laid from {@code from},
     * so its head is that place, and it may end where it first meets one of {@code roads}. With {@code climb} it may
     * zigzag up a slope as a mountain road does.
     */
    List<Route> onward(Hub from,Hub toward,List<Route> roads,boolean climb) {
        return plan(from,toward,roads,climb?Line.CLIMB:Line.ONWARD);
    }

    private enum Line { ORDINARY, CLIMB, FORGOTTEN, ONWARD }

    private List<Route> plan(Hub a,Hub b,List<Route> trunks,Line kind) {
        var layoutA=places.layout(a);
        var layoutB=places.layout(b);
        Point from=door(layoutA,b.center()),to=door(layoutB,a.center());
        double direct=Math.sqrt(Places.distance2(from,to));
        var tier=tier(a,b,direct);
        if (kind==Line.CLIMB && tier==Route.Tier.TRUNK) tier=Route.Tier.LANE;
        int yFrom=deck(from),yTo=deck(to);
        long salt=Places.mix(network.seed^Places.mix(a.key())^b.key());
        if (kind!=Line.ORDINARY) salt=Places.mix(salt^(kind==Line.CLIMB?0x5e7a9b1cL:kind==Line.FORGOTTEN?0xf0e6077eL:0x0a7a2d5eL));
        // The two ends know their buildings. Any other village is kept at a respectful distance from its centre.
        var others=new ArrayList<Point>();
        for (Hub h:places.hubs(new Point((from.x()+to.x())/2,(from.z()+to.z())/2),(int)(direct*0.85)+64))
            if (h.kind()==Kind.VILLAGE && h.key()!=a.key() && h.key()!=b.key()) others.add(h.center());
        var land=new LinkGround(from,to,List.of(layoutA,layoutB),others,trunks,kind!=Line.ORDINARY);
        RoutePlanner.REFUSAL.set("line");
        var legs=kind==Line.CLIMB?Switchbacks.plan(from,to,tier.width,yFrom,yTo,land)
                :RoutePlanner.plan(from,to,tier.width,salt,yFrom,yTo,land);
        if (legs==null) return List.of();
        var head=terminal(a,from,yFrom);
        var tail=terminal(b,to,yTo);
        var lastLeg=legs.get(legs.size()-1);
        Point end=lastLeg.far();
        if (!end.equals(to)) tail=new Route.Terminal(Route.End.TEE,end,lastLeg.height(end),b.center(),b.label());
        var routes=new ArrayList<Route>();
        var road=new RouteChain(head,tail,tier);
        for (int i=0;i<legs.size();i++) {
            var leg=legs.get(i);
            // In the order of travel from a to b: where this leg starts and where it ends.
            var enter=i==0?head:junction(leg,leg.near(),head);
            var leave=i==legs.size()-1?tail:junction(leg,leg.far(),tail);
            int id=(int)(i==0?salt^(salt>>>32):Places.mix(salt+i));
            var route=new Route(id,tier,leg.eastWest(),leg.start(),leg.centers(),leg.stations(),leg.elevations(),
                    leg.reversed()?leave:enter,leg.reversed()?enter:leave,road);
            road.add(route,leg.reversed());
            routes.add(route);
        }
        return List.copyOf(routes);
    }

    private static Route.Tier tier(Hub a,Hub b,double direct) {
        if (!a.settlement() || !b.settlement()) return Route.Tier.TRACK;
        boolean crossroads=a.kind()==Kind.WAYPOINT && b.kind()==Kind.WAYPOINT;
        return crossroads || direct>=640?Route.Tier.TRUNK:Route.Tier.LANE;
    }

    private static Route.Terminal junction(RoutePlanner.Plan leg,Point at,Route.Terminal toward) {
        return new Route.Terminal(Route.End.JUNCTION,at,leg.height(at),toward.target(),toward.label());
    }

    private Route.Terminal terminal(Hub hub,Point at,int height) {
        Route.End kind=switch (hub.kind()) {
            case VILLAGE -> Route.End.VILLAGE;
            case PIXIES -> Route.End.PIXIES;
            case LANDMARK -> Route.End.LANDMARK;
            case WAYPOINT -> Route.End.WAYPOINT;
            case RUIN -> Route.End.RUIN;
        };
        return new Route.Terminal(kind,at,height,hub.center(),hub.label());
    }

    // The street end of a settlement that faces the other place. A village street can end on planks over a lake or
    // a bay. A road that started there would have no bank of its own to land its bridge on, so it leaves from the
    // nearest street end on dry ground whenever the settlement has one.
    private Point door(Layout layout,Point toward) {
        var doors=new ArrayList<>(layout.doors());
        doors.sort(Comparator.comparingLong(door->Places.distance2(door,toward)));
        for (Point door:doors) if (!Column.wet(ground.surface(door.x(),door.z()))) return door;
        return doors.get(0);
    }

    private int deck(Point p) {
        int s=ground.surface(p.x(),p.z());
        return Column.top(s)+(Column.wet(s)?2:0);
    }

    /**
     * The land one link is planned over. The line is chosen from the generator's quick estimate of the surface; the
     * survey of each crossing and cutting later reads the exact terrain.
     */
    private final class LinkGround implements RoutePlanner.Ground {
        private final Point from,to;
        private final List<Layout> ends;
        private final List<Point> others;
        private final List<Route> trunks;
        private final boolean added;

        LinkGround(Point from,Point to,List<Layout> ends,List<Point> others,List<Route> trunks,boolean added) {
            this.from=from;
            this.to=to;
            this.ends=ends;
            this.others=others;
            this.trunks=trunks;
            this.added=added;
        }

        @Override public int height(int x,int z) { return Math.max(Column.top(ground.estimate(x,z)),floor); }
        @Override public boolean wet(int x,int z) { return Column.wet(ground.estimate(x,z)); }
        @Override public boolean sea(int x,int z) { return wet(x,z) && places.ocean(x,sea,z); }

        @Override public int occupied(int x,int z,int y) {
            var p=new Point(x,z);
            for (Point village:others) if (p.distanceTo(village)<=56) return NEAR_BUILDINGS;
            if (p.distanceTo(from)<=24 || p.distanceTo(to)<=24) return 0;
            // A road may follow a village's own streets, as a highway runs through a village. Only its buildings are in
            // the way.
            for (var layout:ends) for (var parcel:layout.parcels())
                if (!parcel.street() && parcel.intersects(x-3,z-3,x+3,z+3) && y+8>=parcel.bottom() && y-3<=parcel.top()) return NEAR_BUILDINGS;
            return 0;
        }

        @Override public int meet(int x,int z) {
            var p=new Point(x,z);
            for (Route r:trunks) {
                int t=r.along(p);
                if (!r.contains(t) || r.fromEnd(t)<16 || !r.passes(p,2)) continue;
                var lane=network.survey(r);
                // Never on a bridge or its approach.
                boolean clear=true;
                for (int d=-12;d<=12 && clear;d+=4) clear=!lane.raised(t+d);
                // A road added by the road styles keeps its trodden mouth off dressed stone as well: the approach of a
                // stone deck or culvert, or a crossroads.
                for (int d=-8;d<=8 && clear && added;d++) clear=lane.quality(t+d)<(DRESSED_STONE-1)*FADE;
                if (clear) return lane.grade(t);
            }
            return RoutePlanner.UNKNOWN;
        }
    }
}
