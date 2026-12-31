package dev.fourwinds.roads.route;

import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.bridge.BridgeAlignment;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.bridge.BridgeSurvey;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Share each completed stretch between chunks. The survey includes crossings, grade and finish. Use the
 * original terrain so a neighbouring chunk's completed road can't change this segment.
 */
public final class RouteSurvey {
    static final int SEGMENT = 128;
    private static final int PAD = 6, REACH = DRESSED_STONE * FADE, MARGIN = REACH + 24;
    public final Route route;
    private final RoadNetwork world;
    private final int lo, hi;
    private final boolean shapeSteps;
    private final AtomicReferenceArray<Segment> segments;
    private final Object[] locks;

    public RouteSurvey(RoadNetwork world, Route route) {
        this.world = world;
        this.route = route;
        shapeSteps = !world.tfc && RoadConfig.GENTLE_CLIMBS.get() && BridgeLook.on();
        lo = route.start() - PAD;
        hi = route.end() + PAD;
        int count = Math.floorDiv(hi - lo, SEGMENT) + 1;
        segments = new AtomicReferenceArray<>(count);
        locks = new Object[count];
        for (int i = 0; i < count; i++)
            locks[i] = new Object();
    }

    private boolean in(int t) { return t >= lo && t <= hi; }

    private Segment segment(int t) {
        int k = Math.floorDiv(t - lo, SEGMENT);
        Segment s = segments.get(k);
        if (s != null) return s;
        synchronized (locks[k]) {
            s = segments.get(k);
            if (s == null) {
                s = new Segment(lo + k * SEGMENT, Math.min(hi, lo + k * SEGMENT + SEGMENT - 1));
                segments.set(k, s);
            }
            return s;
        }
    }

    public BridgeSurvey.Span span(int t) { return in(t) ? segment(t).span(t) : null; }

    public BridgeSurvey.Span built(int t) { return in(t) ? segment(t).built(t) : null; }

    public BridgeBay viaduct(int t) { return in(t) ? segment(t).viaduct(t) : null; }

    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");

    private interface Row<S> { int at(S survey, int row); }

    // Probe only what a proposed junction needs. Do not publish a partial segment.
    // A channel that depends on sounding order falls back to the normal walk.
    private int read(int t, Row<BridgeSurvey> sparse, Row<Segment> full) {
        var s = segments.get((t - lo) / SEGMENT);
        if (s != null && !CHECK) return full.at(s, t);
        var probe = world.previewProbe(route);
        if (probe != null) {
            synchronized (probe) {
                if (!probe.needsSegment()) {
                    int result = sparse.at(probe, t);
                    if (!probe.needsSegment()) {
                        if (CHECK && result != full.at(segment(t), t))
                            throw new AssertionError("Bridge probe mismatch on " + route.route() + " at " + t);
                        return result;
                    }
                }
            }
        }
        return full.at(segment(t), t);
    }

    public boolean raised(int t) {
        return in(t) && read(t, (p, i) -> p.built(i) != null || p.viaduct(i) != null ? 1 : 0,
                (s, i) -> s.built(i) != null || s.viaduct(i) != null ? 1 : 0) != 0;
    }

    public int center(int t) { return in(t) ? read(t, BridgeSurvey::center, Segment::center) : route.center(t); }

    public int grade(int t) { return read(RoadLayout.clamp(t, lo, hi), BridgeSurvey::finalGrade, Segment::grade); }

    public boolean surveyedWet(int t) {
        return in(t) && read(t, (p, i) -> p.surveyedWet(i) ? 1 : 0, (s, i) -> s.wet(i) ? 1 : 0) != 0;
    }

    private int deckWidth(BridgeSurvey.Span span) { return span == null ? 0 : span.timber() ? route.width() : 5; }

    public int deckWidth(int t) {
        return in(t) ? read(t, (p, i) -> deckWidth(p.built(i)), (s, i) -> deckWidth(s.built(i))) : 0;
    }

    public boolean reachesLand(int t) { return in(t) && segment(t).reaches(t); }

    public Point point(int t, int offset) {
        int c = center(t) + offset;
        return route.eastWest() ? new Point(t, c) : new Point(c, t);
    }

    public int offset(Point p) { return p.across(route.eastWest()) - center(route.along(p)); }

    public int deckDepth(int t, int offset) {
        int width = deckWidth(t);
        if (width == 0) width = route.width();
        return BridgeAlignment.deckDepth(width, offset, center(t - 1), center(t), center(t + 1));
    }

    public boolean landingTrack(int t, int offset) {
        if (Math.abs(offset) != 2) return false;
        for (int d = 1; d <= 2; d++)
            for (int side : new int[]{-1, 1}) {
                int row = t + side * d;
                if (raised(row) && deckDepth(row, offset + center(t) - center(row)) >= 1) return true;
            }
        return false;
    }

    public int stepShift(int t, int offset, Point p, int rise, List<Route> routes) {
        if (!shapeSteps || !in(t)) return 0;
        var part = segment(t);
        return StepContours.shift(part.steps, t - part.a, offset, route, p, rise, routes);
    }

    /** Adjust the shoulder height on a diagonal step. UNKNOWN leaves it at the row's own height. */
    public int turnedFloor(int t, int offset, List<Route> routes) {
        if (!shapeSteps || !in(t)) return RoutePlanner.UNKNOWN;
        var part = segment(t);
        int turns = part.turns == null ? 0 : part.turns[t - part.a], most = Math.abs(turns);
        if (most == 0) return RoutePlanner.UNKNOWN;
        int[] run = routes.size() > 1 ? StepContours.run(part, t) : null;
        for (int row = run == null ? 0 : run[0] - 9, end = run == null ? -1 : run[1] + 9; row <= end; row++) {
            if (!route.contains(row)) continue;
            int d = Math.max(0, Math.max(run[0] - row, row - run[1]));
            Point q = route.point(row, 0);
            for (int i = 0; i < routes.size(); i++) {
                var other = routes.get(i);
                if (other.chain() == route.chain()) continue;
                int u = other.along(q);
                if (other.contains(u) && Math.abs(q.across(other.eastWest()) - other.center(u)) <= 8)
                    most = Math.min(most, d / 3 - 1);
                if (most <= 0) return RoutePlanner.UNKNOWN;
            }
        }
        if (Math.abs(turns) > StepContours.MOST) most = Math.abs(turns);
        return StepContours.floor(part, t + StepContours.turn(turns < 0 ? -most : most, offset));
    }

    public int quality(int t) { return in(t) ? segment(t).quality(t) : base(t); }

    public int width(int t) { return in(t) ? segment(t).width(t) : route.width(); }

    /** The stone of the deck that sets this row's finish, or null where the local materials apply. */
    public RoadMaterials palette(int t) {
        return in(t) ? segment(t).palette(t) : null;
    }

    public boolean anchored(int t) { return quality(t) > base(t); }

    private int base(int t) {
        return route.width() == 5 ? highwayFinish(wear(world.seed, route, t)) : TRODDEN * FADE;
    }

    private record Source(int quality, boolean masonry, RoadMaterials palette) {}

    /** One stretch of rows, surveyed with its own bridge survey and a margin wide enough for every fade. */
    private final class Segment implements StepContours.Rows {
        private final int a, b, from, to;
        private final BridgeSurvey.Span[] spans, built;
        private final BridgeBay[] viaducts;
        private final int[] centers, grades, qualities, widths;
        private final short[] steps;
        private final byte[] turns;
        private final boolean[] wet, reaches;
        private final RoadMaterials[] palettes;

        Segment(int a, int b) {
            this.a = a;
            this.b = b;
            from = a - MARGIN;
            to = b + MARGIN;
            int n = to - from + 1;
            spans = new BridgeSurvey.Span[n];
            built = new BridgeSurvey.Span[n];
            viaducts = new BridgeBay[n];
            centers = new int[n];
            grades = new int[n];
            wet = new boolean[n];
            reaches = new boolean[n];
            int m = b - a + 1;
            qualities = new int[m];
            widths = new int[m];
            palettes = new RoadMaterials[m];
            var crossings = new BridgeSurvey(world, route);
            for (int t = from; t <= to; t++) {
                int i = t - from;
                centers[i] = crossings.center(t);
                spans[i] = crossings.span(t);
                built[i] = crossings.built(t);
                viaducts[i] = built[i] == null ? crossings.viaduct(t) : null;
                grades[i] = crossings.finalGrade(t);
                wet[i] = crossings.surveyedWet(t);
                reaches[i] = (spans[i] != null || wet[i]) && crossings.reachesLand(t);
            }
            finish();
            steps = shapeSteps ? StepContours.shape(this, salt(world.seed, route), world.profile.width(route), a, b)
                    : null;
            turns = shapeSteps ? StepContours.turns(this, a, b) : null;
        }

        private boolean local(int t) { return t >= from && t <= to; }

        BridgeSurvey.Span span(int t) { return spans[t - from]; }

        BridgeSurvey.Span built(int t) { return built[t - from]; }

        BridgeBay viaduct(int t) { return viaducts[t - from]; }

        @Override
        public int center(int t) { return centers[t - from]; }

        @Override
        public int grade(int t) { return grades[t - from]; }

        @Override
        public boolean open(int t) {
            return route.contains(t) && route.fromEnd(t) > 2 && !wet(t) && built(t) == null && viaduct(t) == null;
        }

        boolean wet(int t) { return wet[t - from]; }

        boolean reaches(int t) { return reaches[t - from]; }

        int quality(int t) { return qualities[t - a]; }

        int width(int t) { return widths[t - a]; }

        RoadMaterials palette(int t) { return palettes[t - a]; }

        private Source source(int r) {
            var span = built[r - from];
            if (span != null) return span.timber() ? new Source(GRAVELLED * FADE, false, null)
                    : new Source(DRESSED_STONE * FADE, true, span.palette());
            if (viaducts[r - from] != null) return route.width() < 5 ? new Source(GRAVELLED * FADE, false, null)
                    : new Source(DRESSED_STONE * FADE, true, RoadMaterials.construction(world.tfc, "andesite"));
            // Start village gates at gravel.
            // At a crossroads, raise the finish by one grade over the adjoining roads.
            int standard = route.width() == 5 ? PAVED : TRODDEN;
            for (boolean first : new boolean[]{true, false}) {
                if (r != (first ? route.start() : route.end())) continue;
                var end = first ? route.first() : route.last();
                if (end.kind() == Route.End.WAYPOINT) return new Source((standard + 1) * FADE, false, null);
                if (end.kind() == Route.End.VILLAGE) return new Source(GRAVELLED * FADE, false, null);
            }
            return new Source(0, false, null);
        }

        private void finish() {
            int carriageway = world.profile.width(route);
            for (int t = a; t <= b; t++) {
                int quality = base(t), width = carriageway;
                RoadMaterials palette = null;
                int widthReach = (5 - width) * WIDTH_TAPER;
                for (int d = 0; d <= REACH; d++) {
                    if (DRESSED_STONE * FADE - d <= quality && d >= widthReach) break;
                    for (int side = -1; side <= 1; side += 2) {
                        if (d == 0 && side < 0) continue;
                        int r = t + side * d;
                        if (!local(r) || !route.contains(r)) continue;
                        Source s = source(r);
                        if (s.quality() - d > quality) {
                            quality = s.quality() - d;
                            palette = s.palette();
                        }
                        if (s.masonry()) width = Math.max(width, taperedWidth(carriageway, d));
                    }
                }
                qualities[t - a] = quality;
                widths[t - a] = width;
                palettes[t - a] = palette;
            }
        }
    }
}
