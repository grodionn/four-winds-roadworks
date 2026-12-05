package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;

/**
 * One whole road: the legs one link was planned in, in the order of travel from its {@link #head} to its
 * {@link #tail}, joined at {@link Route.End#JUNCTION} bends. Every leg of the road shares this object, so anything
 * worked out per road (its {@link RouteCharacter}, a site halfway along it) comes out the same for every leg, whichever
 * chunk asks first. A route made on its own is a road of one leg.
 *
 * <p>Positions along the road count rows from 0 at the head. The bend where one leg meets the next is the last row of
 * the one and the first row of the other, and has one position.
 *
 * <p>Plain Java; immutable once the planner has added its legs.
 */
final class RouteChain {
    private final Route.Terminal head, tail;
    private final Route.Tier tier;
    private final List<Route> adding=new ArrayList<>();
    private final List<Boolean> turned=new ArrayList<>();
    private volatile Legs legs;
    private volatile RouteCharacter[] characters;

    private record Legs(Route[] routes,boolean[] reversed,int[] from,int length) {}

    /** {@code head} and {@code tail} are the real ends of the road, in the order it was planned. */
    RouteChain(Route.Terminal head,Route.Terminal tail,Route.Tier tier) {
        this.head=head;
        this.tail=tail;
        this.tier=tier;
    }

    static RouteChain solo(Route route) {
        var chain=new RouteChain(route.first(),route.last(),route.tier());
        chain.add(route,false);
        return chain;
    }

    /** Adds the next leg in the order of travel. {@code reversed} when travel runs toward the leg's lower rows. */
    synchronized void add(Route leg,boolean reversed) {
        if (legs!=null) throw new IllegalStateException("The road is already complete");
        adding.add(leg);
        turned.add(reversed);
    }

    private Legs legs() {
        var known=legs;
        if (known!=null) return known;
        synchronized (this) {
            if (legs==null) {
                int n=adding.size();
                var routes=adding.toArray(new Route[0]);
                var reversed=new boolean[n];
                var from=new int[n];
                int at=0;
                for (int i=0;i<n;i++) {
                    reversed[i]=turned.get(i);
                    from[i]=at;
                    at+=routes[i].length()-1;
                }
                legs=new Legs(routes,reversed,from,at+1);
            }
            return legs;
        }
    }

    /** Where the road starts: a village, crossroads, landmark... never a {@link Route.End#JUNCTION}. */
    Route.Terminal head() { return head; }
    /** Where it ends, possibly a {@link Route.End#TEE} on a trunk road. */
    Route.Terminal tail() { return tail; }
    Route.Tier tier() { return tier; }
    /** Rows from the head to the tail along every leg. */
    int length() { return legs().length(); }
    int legCount() { return legs().routes().length; }
    Route leg(int i) { return legs().routes()[i]; }
    /** The legs in the order of travel. */
    List<Route> legsInOrder() { return List.of(legs().routes()); }

    /** The position of a leg in the order of travel, or -1 when it is not part of this road. */
    int index(Route leg) {
        var routes=legs().routes();
        for (int i=0;i<routes.length;i++) if (routes[i]==leg) return i;
        for (int i=0;i<routes.length;i++) if (routes[i].equals(leg)) return i;
        return -1;
    }

    /** True when travel from head to tail runs toward this leg's lower rows. */
    boolean reversed(int i) { return legs().reversed()[i]; }

    /** The position along the road of the first row travelled on leg i. */
    int from(int i) { return legs().from()[i]; }

    /** The position along the road of row t of a leg. Rows beyond the leg are clamped to it. */
    int along(int i,int t) {
        var l=legs();
        var leg=l.routes()[i];
        int row=RoadLayout.clamp(t,leg.start(),leg.end());
        return l.from()[i]+(l.reversed()[i]?leg.end()-row:row-leg.start());
    }

    /** The leg that holds a position along the road; at a bend, the leg that leaves it. */
    int legAt(int s) {
        var l=legs();
        s=RoadLayout.clamp(s,0,l.length()-1);
        for (int i=l.routes().length-1;i>0;i--) if (s>=l.from()[i]) return i;
        return 0;
    }

    /** The row of leg i at a position along the road. */
    int row(int i,int s) {
        var l=legs();
        var leg=l.routes()[i];
        int d=RoadLayout.clamp(s-l.from()[i],0,leg.length()-1);
        return l.reversed()[i]?leg.end()-d:leg.start()+d;
    }

    /** Positions of the bends between legs, where no boundary should fall. */
    int[] bends() {
        var l=legs();
        var bends=new int[Math.max(0,l.routes().length-1)];
        for (int i=1;i<l.routes().length;i++) bends[i-1]=l.from()[i];
        return bends;
    }

    // ---- the road's character, worked out once ----------------------------------------------------------

    RouteCharacter[] characters() { return characters; }

    /** Stores the characters of the legs unless another thread got there first, and returns the stored ones. */
    synchronized RouteCharacter[] remember(RouteCharacter[] made) {
        if (characters==null) characters=made;
        return characters;
    }
}
