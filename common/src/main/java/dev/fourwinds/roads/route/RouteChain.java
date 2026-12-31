package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.gen.RouteCharacter;
import dev.fourwinds.roads.network.Route;
import java.util.ArrayList;
import java.util.List;

/**
 * Positions count rows from the head of the whole road, in travel order. Each leg stores rows in increasing
 * world coordinates, so a westbound or northbound leg runs backwards. A shared bend has one position.
 */
public final class RouteChain {
    private final Route.Terminal head, tail;
    private final Route.Tier tier;
    private final List<Route> adding = new ArrayList<>();
    private final List<Boolean> turned = new ArrayList<>();
    private volatile Legs legs;
    private volatile RouteCharacter[] characters;
    private volatile String plan = "";

    private record Legs(Route[] routes, boolean[] reversed, int[] from, int length) {}

    public RouteChain(Route.Terminal head, Route.Terminal tail, Route.Tier tier) {
        this.head = head;
        this.tail = tail;
        this.tier = tier;
    }

    public static RouteChain solo(Route route) {
        var chain = new RouteChain(route.first(), route.last(), route.tier());
        chain.add(route, false);
        return chain;
    }

    /** Adds the next leg in the order of travel. {@code reversed} when travel runs toward the leg's lower rows. */
    public synchronized void add(Route leg, boolean reversed) {
        if (legs != null) throw new IllegalStateException("The road is already complete");
        adding.add(leg);
        turned.add(reversed);
    }

    private Legs legs() {
        var known = legs;
        if (known != null) return known;
        synchronized (this) {
            if (legs == null) {
                int n = adding.size();
                var routes = adding.toArray(new Route[0]);
                var reversed = new boolean[n];
                var from = new int[n];
                int at = 0;
                for (int i = 0; i < n; i++) {
                    reversed[i] = turned.get(i);
                    from[i] = at;
                    // The last row of this leg is also the first row of the next one.
                    at += routes[i].length() - 1;
                }
                legs = new Legs(routes, reversed, from, at + 1);
            }
            return legs;
        }
    }

    public Route.Terminal head() { return head; }

    public Route.Terminal tail() { return tail; }

    public Route.Tier tier() { return tier; }

    public int length() { return legs().length(); }

    public int legCount() { return legs().routes().length; }

    public Route leg(int i) { return legs().routes()[i]; }

    public List<Route> legsInOrder() { return List.of(legs().routes()); }

    public int index(Route leg) {
        var routes = legs().routes();
        for (int i = 0; i < routes.length; i++)
            if (routes[i] == leg) return i;
        for (int i = 0; i < routes.length; i++)
            if (routes[i].equals(leg)) return i;
        return -1;
    }

    public boolean reversed(int i) { return legs().reversed()[i]; }

    public int from(int i) { return legs().from()[i]; }

    /** The position along the road of row t of a leg. Rows beyond the leg are clamped to it. */
    public int along(int i, int t) {
        var l = legs();
        var leg = l.routes()[i];
        int row = RoadLayout.clamp(t, leg.start(), leg.end());
        return l.from()[i] + (l.reversed()[i] ? leg.end() - row : row - leg.start());
    }

    /** At a bend the shared row belongs to the outgoing leg. */
    public int legAt(int s) {
        var l = legs();
        s = RoadLayout.clamp(s, 0, l.length() - 1);
        for (int i = l.routes().length - 1; i > 0; i--)
            if (s >= l.from()[i]) return i;
        return 0;
    }

    public int row(int i, int s) {
        var l = legs();
        var leg = l.routes()[i];
        int d = RoadLayout.clamp(s - l.from()[i], 0, leg.length() - 1);
        return l.reversed()[i] ? leg.end() - d : leg.start() + d;
    }

    /** Positions of the bends between legs, where no boundary should fall. */
    public int[] bends() {
        var l = legs();
        var bends = new int[Math.max(0, l.routes().length - 1)];
        for (int i = 1; i < l.routes().length; i++)
            bends[i - 1] = l.from()[i];
        return bends;
    }

    public String plan() { return plan; }

    public RouteChain plan(String plan) {
        this.plan = plan;
        return this;
    }

    public RouteCharacter[] characters() { return characters; }

    /** Keep the first complete set of styles published for this road. */
    public synchronized RouteCharacter[] remember(RouteCharacter[] made) {
        if (characters == null) characters = made;
        return characters;
    }
}
