package dev.fourwinds.roads;

import dev.fourwinds.roads.config.RoadConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The road grid for classic worlds. New 1.16.5 worlds use RoadGeneration.
 * Each call may read neighbouring terrain, but all writes belong to the current 16 by 16 tile.
 */
final class LegacyRoads {
    enum Material {
        AIR, STONE, DRESSED, BANK_SURFACE, COBBLE, WORN, GRAVEL, PATH, EARTH, SLIM_POST, FILL, PLANK, POST, BEAM,
        LOW_STONE, LOW_TIMBER, STAIR, TIMBER_STAIR
    }

    interface Land {
        long seed();

        int sea();

        int bed(int x, int z);

        boolean wet(int x, int z);

        boolean ocean(int x, int z);

        boolean natural(int x, int y, int z);

        boolean occupied(int x, int y, int z);

        boolean firm(int x, int y, int z);

        boolean openForStop(int x, int y, int z);

        void put(int x, int y, int z, Material material, int dx, int dz);

        default boolean signposts() { return RoadConfig.ROAD_SIGNPOSTS.get(); }

        void waypost(int x, int y, int z, Spur destination);

        void lighthouse(PierLayout plan, int minX, int minZ);

        List<Point> villages(int x, int z);
    }

    private static final class Cache<V> extends LinkedHashMap<Long, V> {
        private static final long serialVersionUID = 1L;

        Cache() { super(128, 0.75f, true); }

        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, V> eldest) { return size() > 2048; }
    }

    private final LegacyHarbours harbours = new LegacyHarbours(this);
    private final Cache<RoadSection> east = new Cache<>(), north = new Cache<>();
    private final Cache<RoadSection.Junction> nodes = new Cache<>();
    private final Map<Path, Map<Integer, Integer>> contours = new HashMap<>();
    private final Map<Path, Map<Integer, BridgeBay>> drySpans = new HashMap<>();

    private static final int TILE = 16;
    private static final int BAND_REACH = 74;
    private static final int VERGE = 3;
    private static final int MIN_VILLAGE_DISTANCE = 14;
    private static final int MAX_VILLAGE_DISTANCE = 106;
    private static final int VILLAGE_EXIT = 8;
    private static final int SPUR_STEP = 4;

    void generate(Land land, int minX, int minZ) {
        contours.clear();
        drySpans.clear();
        Point middle = new Point(minX + TILE / 2, minZ + TILE / 2);
        Road eastWest = band(land.seed(), true, middle);
        Road northSouth = band(land.seed(), false, middle);
        List<Path> paths = pathsNear(land, middle, eastWest, northSouth);

        for (int z = minZ; z < minZ + TILE; z++) {
            for (int x = minX; x < minX + TILE; x++) {
                paveAt(land, paths, x, z);
            }
        }
        for (Path path : paths) {
            if (!(path instanceof Road)) continue;
            Road road = (Road) path;
            harbours.build(land, road, minX, minZ);
            LegacyRoadside.place(this, land, road, minX, minZ, paths);
        }
        if (land.signposts()) placeMarkers(land, paths, eastWest, northSouth, minX, minZ);
    }

    private List<Path> pathsNear(Land land, Point middle, Road eastWest, Road northSouth) {
        List<Path> paths = new ArrayList<>();
        if (Math.abs(middle.z() - eastWest.index() * SPACING) <= BAND_REACH) paths.add(eastWest);
        if (Math.abs(middle.x() - northSouth.index() * SPACING) <= BAND_REACH) paths.add(northSouth);
        for (Point village : land.villages(middle.x(), middle.z())) {
            Spur link = villageLink(land, village);
            if (link != null && link.near(middle, 24)) paths.add(link);
        }
        return paths;
    }

    private Spur villageLink(Land land, Point village) {
        Road eastWest = nearest(land.seed(), true, village);
        Road northSouth = nearest(land.seed(), false, village);
        int dz = center(land, eastWest, village.x()) - village.z();
        int dx = center(land, northSouth, village.z()) - village.x();
        // The shorter walk wins. A tie goes north or south, as in existing worlds.
        boolean alongX = Math.abs(dx) < Math.abs(dz);
        int delta = alongX ? dx : dz;
        if (Math.abs(delta) <= MIN_VILLAGE_DISTANCE || Math.abs(delta) > MAX_VILLAGE_DISTANCE) return null;

        int exit = VILLAGE_EXIT * Integer.signum(delta);
        Point door = new Point(village.x() + (alongX ? exit : 0), village.z() + (alongX ? 0 : exit));
        Spur original = toRoad(land.seed(), door, alongX, village, false);
        Road main = alongX ? northSouth : eastWest;
        int turn = center(land, main, original.across());
        return new Spur(alongX, turn, original.end(), original.across(), original.bend(), village, false);
    }

    // At a crossing, a walking surface beats a verge. Then choose the wider path, keeping the first on ties.
    private void paveAt(Land land, List<Path> paths, int x, int z) {
        Path best = null;
        boolean bestInside = false;
        int bestRow = 0;
        int bestOffset = 0;
        for (Path path : paths) {
            int row = path.eastWest() ? x : z;
            if (!path.contains(row)) continue;
            int across = path.eastWest() ? z : x;
            int offset = across - center(land, path, row);
            int depth = depth(path.width(), offset);
            if (depth < -VERGE) continue;

            boolean inside = depth >= 0;
            if (best != null) {
                if (bestInside && !inside) continue;
                if (bestInside == inside && best.width() >= path.width()) continue;
            }
            best = path;
            bestInside = inside;
            bestRow = row;
            bestOffset = offset;
        }
        if (best != null) buildColumn(land, best, bestRow, x, z, bestOffset);
    }

    private void placeMarkers(Land land, List<Path> paths, Road eastWest, Road northSouth, int minX, int minZ) {
        if (paths.contains(eastWest) && paths.contains(northSouth)) {
            Point corner = junction(land, northSouth.index(), eastWest.index()).point();
            int x = corner.x() + 5;
            int z = corner.z() + 5;
            if (inTile(x, z, minX, minZ)) marker(land, x, z, null);
        }
        for (Path path : paths) {
            if (!(path instanceof Spur)) continue;
            Spur spur = (Spur) path;
            Point sign = spur.point(spur.signTurn(), 3);
            if (inTile(sign.x(), sign.z(), minX, minZ)) marker(land, sign.x(), sign.z(), spur);
        }
    }

    private void marker(Land land, int x, int z, Spur target) {
        int bed = land.bed(x, z);
        if (land.wet(x, z) || land.occupied(x, bed, z) || !land.natural(x, bed + 1, z)) return;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(land.bed(x + dx, z + dz) - bed) > 1) return;
            }
        }
        land.waypost(x, bed + 1, z, target);
    }

    // The road grid gives a first guess at each junction. On a slope the junction may have moved
    // to a flatter spot, so a row near the boundary can belong to the next or previous section.
    private RoadSection section(Land land, Road road, int row) {
        int span = Math.floorDiv(row, SPACING);
        int phase = Math.floorMod(row, SPACING);
        if (phase < RoadSection.JUNCTION_SHIFT && row < junction(land, road, span).point().along(road.eastWest())) {
            span--;
        } else if (phase >= SPACING - RoadSection.JUNCTION_SHIFT
                && row >= junction(land, road, span + 1).point().along(road.eastWest())) {
            span++;
        }
        final int index = span;
        Cache<RoadSection> sections = road.eastWest() ? east : north;
        return sections.computeIfAbsent(pair(road.index(), index), key -> new RoadSection(road,
                junction(land, road, index), junction(land, road, index + 1), land.sea(),
                (x, z) -> grade(land, x, z), Collections.emptyList(), (x, z) -> land.wet(x, z) ? 1 : 0));
    }

    private RoadSection.Junction junction(Land land, Road road, int span) {
        return road.eastWest() ? junction(land, span, road.index()) : junction(land, road.index(), span);
    }

    private RoadSection.Junction junction(Land land, int x, int z) {
        return nodes.computeIfAbsent(pair(x, z),
                key -> RoadSection.survey(x * SPACING, z * SPACING, land.sea(), (a, b) -> grade(land, a, b)));
    }

    private static long pair(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static int grade(Land land, int x, int z) {
        return land.wet(x, z) ? Math.max(land.bed(x, z), land.sea() + 1) : land.bed(x, z);
    }

    private int center(Land land, Path path, int row) {
        if (!(path instanceof Road)) return path.center(row);
        Road road = (Road) path;
        return section(land, road, row).center(road, row);
    }

    private int plannedHeight(Land land, Path path, int row) {
        if (path instanceof Road) return section(land, (Road) path, row).elevation(row);
        // A village spur takes a height every four rows, including on the negative side of the map.
        int start = row - Math.floorMod(row, SPUR_STEP);
        Point first = path.point(start, 0);
        Point last = path.point(start + SPUR_STEP, 0);
        int fromY = grade(land, first.x(), first.z());
        int toY = grade(land, last.x(), last.z());
        return RoadSection.interpolate(fromY, toY, row - start, SPUR_STEP);
    }

    int height(Land land, Path path, int row) {
        int start = Math.floorDiv(row, CONTOUR_STEP) * CONTOUR_STEP;
        int end = start + CONTOUR_STEP;
        Map<Integer, Integer> knots = contours.computeIfAbsent(path, p -> new HashMap<>());
        int fromY = knots.computeIfAbsent(start, at -> contour(land, path, at));
        int toY = knots.computeIfAbsent(end, at -> contour(land, path, at));
        // Preserve the original curve when both ends still sit at the planned height.
        if (fromY == plannedHeight(land, path, start) && toY == plannedHeight(land, path, end)) {
            return plannedHeight(land, path, row);
        }
        return RoadSection.interpolate(fromY, toY, row - start, CONTOUR_STEP);
    }

    // Follow the ground between junctions. Moving a junction would leave a step on the road that meets it.
    private int contour(Land land, Path path, int row) {
        int planned = plannedHeight(land, path, row);
        if (!path.contains(row)) return planned;
        if (path instanceof Road) {
            int nearest = Math.floorDiv(row + SPACING / 2, SPACING);
            int junctionRow = junction(land, (Road) path, nearest).point().along(path.eastWest());
            if (Math.abs(row - junctionRow) <= CONTOUR_STEP + 3) return planned;
        } else {
            Spur spur = (Spur) path;
            int toEnd = Math.min(Math.abs(row - spur.turn()), Math.abs(row - spur.end()));
            if (toEnd <= CONTOUR_STEP) return planned;
        }
        Point point = on(land, path, row);
        if (land.wet(point.x(), point.z())) return planned;
        int before = plannedHeight(land, path, row - CONTOUR_STEP);
        int after = plannedHeight(land, path, row + CONTOUR_STEP);
        return groundedKnot(planned, before, after, land.bed(point.x(), point.z()));
    }

    Point on(Land land, Path path, int row) {
        int across = center(land, path, row);
        return path.eastWest() ? new Point(row, across) : new Point(across, row);
    }

    private boolean wet(Land land, Path path, int row) {
        Point point = on(land, path, row);
        return land.wet(point.x(), point.z());
    }

    private static boolean inTile(int x, int z, int minX, int minZ) {
        return x >= minX && x < minX + TILE && z >= minZ && z < minZ + TILE;
    }

    // The roof rises towards the centre. Timber ribs take one block of the clearance.
    static int vaultClearance(int depth, boolean betweenRibs) {
        return 7 + clamp(depth, -3, 1) + (betweenRibs ? 1 : 0);
    }

    private static final int MAX_BANK_DISTANCE = 56;
    private static final int MAX_TIMBER_DISTANCE = 20;
    private static final int MAX_PIER_HEIGHT = 22;
    private static final int MAX_BANK_HEIGHT = 4;
    private static final int MAX_DRY_SPAN = 24;
    private static final int TUNNEL_CUT = 8;
    private static final int RIB_SPACING = 7;

    // One column belongs to the roadway, its edge (depth 0) or the verge outside it (negative depth).
    private void buildColumn(Land land, Path path, int row, int x, int z, int offset) {
        int bed = land.bed(x, z);
        int deck = height(land, path, row);
        int depth = depth(path.width(), offset);
        if (land.occupied(x, deck, z)) return;

        // The centre line decides whether the entire row is a crossing.
        if (wet(land, path, row)) {
            riverColumn(land, path, row, x, z, offset, depth, bed);
            return;
        }
        if (deck < 3 || deck > 245) return;
        BridgeBay ravine = drySpan(land, path, row);
        if (ravine != null && depth >= 0) {
            spanColumn(land, path, x, z, row, offset, depth, bed, deck, ravine, path.width() < 5, true);
            return;
        }
        if (land.wet(x, z)) return;

        boolean tunnel = bed >= deck + TUNNEL_CUT;
        if (depth < 0) {
            if (!tunnel && ravine == null) bank(land, path, x, z, bed, deck, -depth);
            if (tunnel && depth >= -2) tunnelSide(land, path, row, x, z, deck, depth);
            return;
        }
        paveLand(land, path, row, x, z, offset, depth, bed, deck, tunnel);
    }

    private void riverColumn(Land land, Path path, int row, int x, int z, int offset, int depth, int bed) {
        int left = row;
        int right = row;
        while (row - left <= MAX_BANK_DISTANCE && wet(land, path, left))
            left--;
        while (right - row <= MAX_BANK_DISTANCE && wet(land, path, right))
            right++;
        int distance = right - left;
        if (distance > MAX_BANK_DISTANCE || land.ocean(x, z) || depth < 0) return;

        // Join the walking heights on the banks. Allow one block of rise per two rows, rounding up.
        int leftY = Math.max(land.sea() + 1, height(land, path, left));
        int rightY = Math.max(land.sea() + 1, height(land, path, right));
        if (Math.abs(leftY - rightY) > (distance + 1) / 2) return;
        int deck = RoadSection.interpolate(leftY, rightY, row - left, distance);
        if (deck - bed > MAX_PIER_HEIGHT) return;

        boolean timber = path.width() < 5 && distance <= MAX_TIMBER_DISTANCE;
        BridgeBay bay = BridgeBay.at(row, left, right, true, timber, 0);
        boolean rail = distance > 7 || gap(land, path, left) || gap(land, path, right);
        spanColumn(land, path, x, z, row, offset, depth, bed, deck, bay, timber, rail);
    }

    private boolean gap(Land land, Path path, int row) {
        if (!path.contains(row)) return false;
        Point center = on(land, path, row);
        if (land.wet(center.x(), center.z())) return false;
        return height(land, path, row) - land.bed(center.x(), center.z()) > MAX_BANK_HEIGHT;
    }

    private BridgeBay drySpan(Land land, Path path, int row) {
        Map<Integer, BridgeBay> rows = drySpans.computeIfAbsent(path, p -> new HashMap<>());
        // A cached null means the road can rest on the ground or on an earth bank.
        if (rows.containsKey(row)) return rows.get(row);
        BridgeBay bay = null;
        if (gap(land, path, row)) {
            int left = row;
            int right = row;
            while (row - left <= MAX_DRY_SPAN && gap(land, path, left - 1))
                left--;
            while (right - row <= MAX_DRY_SPAN && gap(land, path, right + 1))
                right++;
            bay = left == right ? new BridgeBay(row, row + 1)
                    : BridgeBay.at(row, left, right, right - left <= MAX_DRY_SPAN, path.width() < 5, 0);
        }
        rows.put(row, bay);
        return bay;
    }

    private void spanColumn(Land land, Path path, int x, int z, int row, int offset, int depth, int bed, int deck,
            BridgeBay bay, boolean timber, boolean rail) {
        int bottom;
        if (timber)
            bottom = bay.support(row) && depth == 0 ? bed : deck - 1;
        else
            bottom = bay.masonryPier(row) ? bed : Math.max(bed, deck - bay.soffit(row));

        for (int y = Math.max(1, bottom); y < deck; y++) {
            Material support = Material.STONE;
            if (timber) support = y < deck - 1 ? Material.POST : Material.BEAM;
            put(land, x, y, z, support, path, 1);
        }
        boolean bearing = bay.support(row) && bay.right() - bay.left() >= 5;
        Material surface = bearing ? Material.DRESSED : Material.STONE;
        put(land, x, deck, z, timber ? Material.PLANK : surface, path, 1);
        clear(land, x, deck + 1, z, 4);

        // On the narrowest tracks only one side has room for a rail.
        if (rail && depth == 0 && (path.width() >= 4 || offset < 0)) {
            Material stoneRail = bearing ? Material.STONE : Material.LOW_STONE;
            put(land, x, deck + 1, z, timber ? Material.LOW_TIMBER : stoneRail, path, 1);
        }
    }

    private static void tunnelSide(Land land, Path path, int row, int x, int z, int deck, int depth) {
        int clearance = vaultClearance(depth, true);
        clear(land, x, deck + 1, z, clearance);
        if (depth == -2 && Math.floorMod(row, RIB_SPACING) == 0) {
            for (int y = deck + 1; y <= deck + clearance; y++)
                put(land, x, y, z, Material.POST, path, 1);
        }
    }

    private void paveLand(Land land, Path path, int row, int x, int z, int offset, int depth,
            int bed, int deck, boolean tunnel) {
        Tread tread = path.width() < 5 && !tunnel ? track(land.seed(), path, row, offset) : null;
        if (depth == 0 && !tunnel && (deck - bed > 3 || tread == Tread.TURF && bed <= deck + 1)) {
            bank(land, path, x, z, bed, deck, 1);
            return;
        }
        // Leave the last solid block over a cave intact.
        if (!tunnel && deck <= bed && land.firm(x, deck, z) && land.openForStop(x, deck - 1, z)) {
            clear(land, x, deck + 1, z, Math.max(5, bed - deck + 1));
            return;
        }

        Material fill = tread != null && deck - bed <= MAX_BANK_HEIGHT ? Material.EARTH : Material.FILL;
        for (int y = bed + 1; y < deck; y++)
            put(land, x, y, z, fill, path, 1);
        Material surface = paving(path, depth, tread, wear(land.seed(), path, row));
        put(land, x, deck, z, surface, path, 1);

        int clearance = tunnel ? vaultClearance(depth, true) : Math.max(5, bed - deck + 1);
        clear(land, x, deck + 1, z, clearance);
        if (tunnel && Math.floorMod(row, RIB_SPACING) == 0) {
            put(land, x, deck + clearance, z, Material.BEAM, path, 1);
        }
        int ahead = height(land, path, row + 1);
        int back = height(land, path, row - 1);
        if (ahead == deck + 1 || back == deck + 1) {
            put(land, x, deck + 1, z, Material.STAIR, path, ahead > deck ? 1 : -1);
        }
    }

    private static Material paving(Path path, int depth, Tread tread, int wear) {
        if (path.width() == 5) {
            if (depth == 0) return Material.COBBLE;
            return wear < 32 ? Material.WORN : Material.STONE;
        }
        if (tread == Tread.GRAVEL) return Material.GRAVEL;
        if (tread == Tread.PATH) return Material.PATH;
        return tread == null ? Material.COBBLE : Material.EARTH;
    }

    private static void bank(Land land, Path path, int x, int z, int bed, int deck, int distance) {
        int rise = deck - bed;
        if (rise < 2 || rise > MAX_BANK_HEIGHT || !land.firm(x, bed, z)) return;
        int top = bankHeight(distance, bed, deck, true);
        if (top <= bed) return;
        for (int y = bed + 1; y <= top + 1; y++) {
            if (!land.openForStop(x, y, z) || land.occupied(x, y, z)) return;
        }
        for (int y = bed + 1; y < top; y++)
            put(land, x, y, z, Material.EARTH, path, 1);
        put(land, x, top, z, Material.BANK_SURFACE, path, 1);
    }

    private static void clear(Land land, int x, int first, int z, int count) {
        for (int y = first; y < first + count; y++) {
            if (land.natural(x, y, z)) land.put(x, y, z, Material.AIR, 0, 0);
        }
    }

    private static void put(Land land, int x, int y, int z, Material material, Path path, int direction) {
        if (!land.natural(x, y, z)) return;
        int dx = path.eastWest() ? direction : 0;
        int dz = path.eastWest() ? 0 : direction;
        land.put(x, y, z, material, dx, dz);
    }
}
