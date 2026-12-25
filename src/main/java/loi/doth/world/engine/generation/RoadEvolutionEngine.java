package loi.doth.world.engine.generation;

import loi.doth.config.WorldScaleConstants;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.BiomeBand;
import loi.doth.world.data.Evolution.RoadSegment;
import loi.doth.world.data.Evolution.RoadPoint;
import loi.doth.world.data.Evolution.RoadNode;

import java.util.*;

public final class RoadEvolutionEngine {

    public static final int MAX_ROADS_PER_SITE = 3;
    public static final int DEFAULT_GRID_STEP_CHUNKS = 4;
    public static final int DEFAULT_SEARCH_PAD_CELLS = 10;
    public static final double DEFAULT_MAX_SPAN_CHUNKS = 220.0;
    public static final double SCARCITY_SPAN_MULTIPLIER = 1.8;
    public static final double SCARCITY_WEIGHT_PER_KIND = 0.75;
    public static final double SCARCITY_VOLUME_BONUS = 0.12;
    public static final double CORRIDOR_CHUNKS = 28.0;
    public static final double MAX_MIGRATION_BONUS = 0.24;
    public static final double CROSS_POLITY_ATTITUDE_BONUS = 0.18;

    private static final double EXISTING_ROAD_COST_FACTOR = 0.18;
    private static final double GRAFT_MAX_DIST_CHUNKS = 10.0;
    private static final double GRAFT_PARALLEL_COS = 0.75;
    private static final int MAX_CACHED_ROAD_SETS = 64;

    private static final Map<String, List<RoadSegment>> ROAD_CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<>(32, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, List<RoadSegment>> eldest) {
                            return size() > MAX_CACHED_ROAD_SETS;
                        }
                    }
            );

    private RoadEvolutionEngine() {
    }

    public static void clearCache() {
        ROAD_CACHE.clear();
    }

    /** 按当前文明步（10 年/轮）与存活节点集合懒构建或复用路网 */
    public static List<RoadSegment> getOrBuildRoadsAtStep(
            long worldSeed,
            long geoSeed,
            double geoTime,
            int civStep,
            List<RoadNode> activeNodes
    ) {
        if (activeNodes == null || activeNodes.size() < 2) {
            return List.of();
        }
        // 地形以 1e-4/轮极慢演化，每 100 轮（1000 年 = 0.01 创世轮）刷新一次地形桶
        long terrainBucket = Math.round(geoTime * 100.0);
        StringBuilder sig = new StringBuilder(activeNodes.size() * 20 + 48);
        sig.append(worldSeed).append('|').append(terrainBucket).append('|');
        List<RoadNode> ordered = new ArrayList<>(activeNodes);
        ordered.sort(Comparator.comparing(RoadNode::settlementId));
        for (RoadNode node : ordered) {
            sig.append(node.settlementId()).append(':').append(node.polityId()).append(',');
        }
        String cacheKey = sig.toString();
        return ROAD_CACHE.computeIfAbsent(
                cacheKey,
                k -> buildNetwork(worldSeed, geoSeed, geoTime, civStep, ordered)
        );
    }

    /** 靠近现有道路网给迁徙候选点带来的概率加成 */
    public static double computeRoadMigrationBonus(
            double targetChunkX,
            double targetChunkZ,
            int civStep,
            List<RoadSegment> roads
    ) {
        if (roads == null || roads.isEmpty()) {
            return 0.0;
        }
        double nearest = Double.MAX_VALUE;
        for (RoadSegment r : roads) {
            if (r.builtStep() > civStep || r.waypoints().size() < 2) {
                continue;
            }
            List<RoadPoint> pts = r.waypoints();
            for (int i = 0; i < pts.size() - 1; i++) {
                RoadPoint a = pts.get(i);
                RoadPoint b = pts.get(i + 1);
                double d = pointToSegmentDistance(
                        targetChunkX, targetChunkZ, a.chunkX(), a.chunkZ(), b.chunkX(), b.chunkZ()
                );
                if (d < nearest) {
                    nearest = d;
                }
            }
        }
        if (nearest >= CORRIDOR_CHUNKS) {
            return 0.0;
        }
        return (1.0 - nearest / CORRIDOR_CHUNKS) * MAX_MIGRATION_BONUS;
    }

    /** 判断两个政权在指定演化轮是否已修通跨政权道路 */
    public static boolean hasCrossPolityRoad(
            String polityA,
            String polityB,
            int civStep,
            List<RoadSegment> roads
    ) {
        if (polityA == null || polityB == null || polityA.equals(polityB) || roads == null) {
            return false;
        }
        for (RoadSegment r : roads) {
            if (!r.crossPolity() || r.builtStep() > civStep) {
                continue;
            }
            boolean forward = polityA.equals(r.fromPolityId()) && polityB.equals(r.toPolityId());
            boolean reverse = polityA.equals(r.toPolityId()) && polityB.equals(r.fromPolityId());
            if (forward || reverse) {
                return true;
            }
        }
        return false;
    }

    private static List<RoadSegment> buildNetwork(
            long worldSeed,
            long geoSeed,
            double geoTime,
            int civStep,
            List<RoadNode> active
    ) {
        Map<String, Long> polityMask = new HashMap<>();
        for (RoadNode node : active) {
            polityMask.merge(node.polityId(), node.resourceMask(), (a, b) -> a | b);
        }

        double maxSpanSq = DEFAULT_MAX_SPAN_CHUNKS * DEFAULT_MAX_SPAN_CHUNKS;
        double tradeSpan = DEFAULT_MAX_SPAN_CHUNKS * SCARCITY_SPAN_MULTIPLIER;
        double tradeSpanSq = tradeSpan * tradeSpan;
        Map<String, RoadSegment> byPair = new LinkedHashMap<>();

        for (int i = 0; i < active.size(); i++) {
            RoadNode a = active.get(i);
            long maskA = polityMask.getOrDefault(a.polityId(), a.resourceMask());

            List<double[]> candidates = new ArrayList<>();
            for (int j = 0; j < active.size(); j++) {
                if (i == j) {
                    continue;
                }
                RoadNode b = active.get(j);
                double dx = b.chunkX() - a.chunkX();
                double dz = b.chunkZ() - a.chunkZ();
                double dSq = dx * dx + dz * dz;
                if (dSq < 16.0 || dSq > tradeSpanSq) {
                    continue;
                }
                long maskB = polityMask.getOrDefault(b.polityId(), b.resourceMask());
                int missingFromA = Long.bitCount((~maskA) & b.resourceMask());
                int missingFromB = Long.bitCount((~maskB) & a.resourceMask());
                if (missingFromA + missingFromB == 0 && dSq > maxSpanSq) {
                    continue;
                }
                double dist = Math.sqrt(dSq);
                double effCost = dist / (1.0 + missingFromA * SCARCITY_WEIGHT_PER_KIND + missingFromB * 0.35);
                candidates.add(new double[]{j, effCost, missingFromA});
            }
            candidates.sort(Comparator.comparingDouble(c -> c[1]));

            int connected = 0;
            for (double[] cand : candidates) {
                if (connected >= MAX_ROADS_PER_SITE) {
                    break;
                }
                RoadNode b = active.get((int) cand[0]);
                int missingKinds = (int) cand[2];
                String pairKey = pairKey(a.settlementId(), b.settlementId());
                if (byPair.containsKey(pairKey)) {
                    connected++;
                    continue;
                }

                List<RoadSegment> existing = new ArrayList<>(byPair.values());
                List<RoadPoint> raw = routeAStar(
                        geoSeed, geoTime,
                        a.chunkX(), a.chunkZ(),
                        b.chunkX(), b.chunkZ(),
                        missingKinds > 0,
                        existing
                );
                List<RoadPoint> waypoints = graftOntoExisting(raw, existing);
                if (waypoints.size() < 2) {
                    continue;
                }
                connected++;

                boolean crossPolity = !a.polityId().equals(b.polityId());
                double baseAttitude = crossPolity
                        ? deterministicAttitude(worldSeed, a.polityId(), b.polityId())
                        : 0.78;
                double roadBoost = crossPolity ? CROSS_POLITY_ATTITUDE_BONUS : 0.22;
                double scaleAvg = 0.5 * (a.scaleFactor() + b.scaleFactor());
                double volume = Math.clamp(
                        (baseAttitude + roadBoost + missingKinds * SCARCITY_VOLUME_BONUS)
                                * (0.45 + 0.55 * scaleAvg),
                        0.18,
                        1.0
                );
                double len = polylineLength(waypoints);
                String roadId = "RD_" + a.settlementId() + "__" + b.settlementId();
                byPair.put(pairKey, new RoadSegment(
                        roadId,
                        a.settlementId(),
                        b.settlementId(),
                        a.polityId(),
                        b.polityId(),
                        waypoints,
                        civStep,
                        crossPolity,
                        volume,
                        len
                ));
            }
        }
        return new ArrayList<>(byPair.values());
    }

    private static List<RoadPoint> routeAStar(
            long geoSeed,
            double geoTime,
            double x1,
            double z1,
            double x2,
            double z2,
            boolean scarceRoute,
            List<RoadSegment> existingRoads
    ) {
        BiomeBand startBiome = sampleBiome(geoSeed, geoTime, (int) Math.floor(x1), (int) Math.floor(z1));
        BiomeBand goalBiome = sampleBiome(geoSeed, geoTime, (int) Math.floor(x2), (int) Math.floor(z2));
        if (startBiome == BiomeBand.OCEAN || goalBiome == BiomeBand.OCEAN) {
            return List.of();
        }

        int step = DEFAULT_GRID_STEP_CHUNKS;
        int sx = (int) Math.round(x1 / step);
        int sz = (int) Math.round(z1 / step);
        int gx = (int) Math.round(x2 / step);
        int gz = (int) Math.round(z2 / step);
        int pad = scarceRoute ? DEFAULT_SEARCH_PAD_CELLS : 6;
        int minX = Math.min(sx, gx) - pad;
        int maxX = Math.max(sx, gx) + pad;
        int minZ = Math.min(sz, gz) - pad;
        int maxZ = Math.max(sz, gz) + pad;
        int w = maxX - minX + 1;
        int h = maxZ - minZ + 1;
        int total = w * h;
        if (total <= 0 || total > 16384) {
            return List.of();
        }

        boolean[] onExisting = markExistingCells(existingRoads, minX, minZ, w, h, step);
        int startIdx = (sz - minZ) * w + (sx - minX);
        int goalIdx = (gz - minZ) * w + (gx - minX);

        double[] gScore = new double[total];
        double[] cachedCost = new double[total];
        int[] cameFrom = new int[total];
        boolean[] closed = new boolean[total];
        Arrays.fill(gScore, Double.POSITIVE_INFINITY);
        Arrays.fill(cachedCost, -1.0);
        Arrays.fill(cameFrom, -1);

        record Node(int idx, double g, double f) {
        }
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        gScore[startIdx] = 0.0;
        double hypot = Math.hypot(gx - sx, gz - sz);
        open.add(new Node(startIdx, 0.0, hypot));

        int[][] dirs = {
                {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
        };
        int maxExpanded = Math.clamp((int) (hypot * (scarceRoute ? 28 : 18)), 128, total);
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxExpanded) {
            Node cur = open.poll();
            int curIdx = cur.idx();
            if (closed[curIdx]) {
                continue;
            }
            if (curIdx == goalIdx) {
                List<RoadPoint> rev = new ArrayList<>();
                int trace = curIdx;
                while (trace != startIdx && trace != -1) {
                    int tx = minX + (trace % w);
                    int tz = minZ + (trace / w);
                    rev.add(new RoadPoint(tx * (double) step, tz * (double) step));
                    trace = cameFrom[trace];
                }
                List<RoadPoint> out = new ArrayList<>(rev.size() + 2);
                out.add(new RoadPoint(x1, z1));
                for (int i = rev.size() - 1; i >= 0; i--) {
                    out.add(rev.get(i));
                }
                out.set(out.size() - 1, new RoadPoint(x2, z2));
                return out;
            }
            closed[curIdx] = true;
            expanded++;

            int cx = minX + (curIdx % w);
            int cz = minZ + (curIdx / w);
            for (int[] d : dirs) {
                int nx = cx + d[0];
                int nz = cz + d[1];
                if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) {
                    continue;
                }
                if (d[0] != 0 && d[1] != 0) {
                    int sideA = (cz - minZ) * w + ((cx + d[0]) - minX);
                    int sideB = ((cz + d[1]) - minZ) * w + (cx - minX);
                    double cA = cellCost(geoSeed, geoTime, cachedCost, sideA, cx + d[0], cz, step, onExisting);
                    double cB = cellCost(geoSeed, geoTime, cachedCost, sideB, cx, cz + d[1], step, onExisting);
                    if (!Double.isFinite(cA) && !Double.isFinite(cB)) {
                        continue;
                    }
                }
                int nextIdx = (nz - minZ) * w + (nx - minX);
                if (closed[nextIdx]) {
                    continue;
                }
                double stepCost = cellCost(geoSeed, geoTime, cachedCost, nextIdx, nx, nz, step, onExisting);
                if (!Double.isFinite(stepCost)) {
                    if (nextIdx != goalIdx) {
                        continue;
                    }
                    stepCost = 4.0;
                }
                double moveLen = (d[0] != 0 && d[1] != 0) ? 1.4142135623730951 : 1.0;
                double tentativeG = cur.g() + moveLen * stepCost;
                if (tentativeG < gScore[nextIdx]) {
                    cameFrom[nextIdx] = curIdx;
                    gScore[nextIdx] = tentativeG;
                    open.add(new Node(nextIdx, tentativeG, tentativeG + Math.hypot(gx - nx, gz - nz)));
                }
            }
        }
        return List.of();
    }

    private static double cellCost(
            long geoSeed,
            double geoTime,
            double[] cache,
            int idx,
            int gx,
            int gz,
            int step,
            boolean[] onExisting
    ) {
        double c = cache[idx];
        if (c < 0.0) {
            BiomeBand b = sampleBiome(geoSeed, geoTime, gx * step, gz * step);
            c = biomeStepCost(b);
            if (Double.isFinite(c) && onExisting != null && onExisting[idx]) {
                c *= EXISTING_ROAD_COST_FACTOR;
            }
            cache[idx] = c;
        }
        return c;
    }

    private static double biomeStepCost(BiomeBand biome) {
        return switch (biome) {
            case OCEAN -> Double.POSITIVE_INFINITY;
            case PLAINS, STEPPE -> 1.0;
            case COAST -> 1.15;
            case FOREST, TAIGA -> 1.35;
            case DESERT, TUNDRA -> 1.55;
            case MOUNTAINS, ICE_CAVES -> 2.40;
            case VOLCANIC -> 3.0;
        };
    }

    private static BiomeBand sampleBiome(long geoSeed, double geoTime, int chunkX, int chunkZ) {
        int ax = Math.floorDiv(chunkX, WorldScaleConstants.AREA_CHUNKS);
        int az = Math.floorDiv(chunkZ, WorldScaleConstants.AREA_CHUNKS);
        AreaField field = TerrainSimulator.getOrComputeArea(geoSeed, ax, az, geoTime);
        int lx = Math.floorMod(chunkX, WorldScaleConstants.AREA_CHUNKS);
        int lz = Math.floorMod(chunkZ, WorldScaleConstants.AREA_CHUNKS);
        int ord = field.biomeOrdinals()[field.index(lx, lz)] & 0xFF;
        BiomeBand[] bands = BiomeBand.values();
        return ord < bands.length ? bands[ord] : BiomeBand.OCEAN;
    }

    private static boolean[] markExistingCells(
            List<RoadSegment> existing,
            int minX,
            int minZ,
            int w,
            int h,
            int step
    ) {
        if (existing == null || existing.isEmpty()) {
            return null;
        }
        boolean[] mask = new boolean[w * h];
        for (RoadSegment r : existing) {
            List<RoadPoint> pts = r.waypoints();
            for (int i = 0; i < pts.size() - 1; i++) {
                RoadPoint a = pts.get(i);
                RoadPoint b = pts.get(i + 1);
                int samples = Math.max(1, (int) Math.ceil(
                        Math.hypot(b.chunkX() - a.chunkX(), b.chunkZ() - a.chunkZ()) / step
                ));
                for (int s = 0; s <= samples; s++) {
                    double t = s / (double) samples;
                    int gx = (int) Math.round((a.chunkX() + (b.chunkX() - a.chunkX()) * t) / step) - minX;
                    int gz = (int) Math.round((a.chunkZ() + (b.chunkZ() - a.chunkZ()) * t) / step) - minZ;
                    if (gx >= 0 && gx < w && gz >= 0 && gz < h) {
                        mask[gz * w + gx] = true;
                    }
                }
            }
        }
        return mask;
    }

    private static List<RoadPoint> graftOntoExisting(
            List<RoadPoint> path,
            List<RoadSegment> existingRoads
    ) {
        if (path == null || path.size() < 3 || existingRoads == null || existingRoads.isEmpty()) {
            return path;
        }
        List<RoadPoint> snapped = new ArrayList<>(path.size());
        snapped.add(path.getFirst());
        RoadSegment locked = null;

        for (int i = 1; i < path.size() - 1; i++) {
            RoadPoint prev = path.get(i - 1);
            RoadPoint cur = path.get(i);
            RoadPoint next = path.get(i + 1);
            double tx = next.chunkX() - prev.chunkX();
            double tz = next.chunkZ() - prev.chunkZ();
            double tLen = Math.hypot(tx, tz);
            if (tLen < 1e-6) {
                snapped.add(cur);
                continue;
            }
            double ux = tx / tLen;
            double uz = tz / tLen;

            RoadPoint target = null;
            if (locked != null) {
                target = findParallelSnap(locked, cur, ux, uz);
                if (target == null) {
                    locked = null;
                }
            }
            if (target == null) {
                double best = GRAFT_MAX_DIST_CHUNKS;
                for (RoadSegment road : existingRoads) {
                    RoadPoint cand = findParallelSnap(road, cur, ux, uz);
                    if (cand != null) {
                        double d = Math.hypot(cur.chunkX() - cand.chunkX(), cur.chunkZ() - cand.chunkZ());
                        if (d < best) {
                            best = d;
                            target = cand;
                            locked = road;
                        }
                    }
                }
            }
            snapped.add(target != null ? target : cur);
        }
        snapped.add(path.getLast());
        return dedupe(snapped);
    }

    private static RoadPoint findParallelSnap(RoadSegment road, RoadPoint cur, double ux, double uz) {
        double best = GRAFT_MAX_DIST_CHUNKS;
        RoadPoint out = null;
        List<RoadPoint> pts = road.waypoints();
        for (int i = 0; i < pts.size() - 1; i++) {
            RoadPoint a = pts.get(i);
            RoadPoint b = pts.get(i + 1);
            double sx = b.chunkX() - a.chunkX();
            double sz = b.chunkZ() - a.chunkZ();
            double sLenSq = sx * sx + sz * sz;
            if (sLenSq < 1e-6) {
                continue;
            }
            if (Math.abs((ux * sx + uz * sz) / Math.sqrt(sLenSq)) < GRAFT_PARALLEL_COS) {
                continue;
            }
            double proj = Math.clamp(
                    ((cur.chunkX() - a.chunkX()) * sx + (cur.chunkZ() - a.chunkZ()) * sz) / sLenSq,
                    0.0,
                    1.0
            );
            double px = a.chunkX() + proj * sx;
            double pz = a.chunkZ() + proj * sz;
            double d = Math.hypot(cur.chunkX() - px, cur.chunkZ() - pz);
            if (d < best) {
                best = d;
                out = new RoadPoint(px, pz);
            }
        }
        return out;
    }

    private static List<RoadPoint> dedupe(List<RoadPoint> pts) {
        if (pts.size() <= 2) {
            return pts;
        }
        List<RoadPoint> out = new ArrayList<>(pts.size());
        out.add(pts.getFirst());
        for (int i = 1; i < pts.size() - 1; i++) {
            RoadPoint prev = out.getLast();
            RoadPoint cur = pts.get(i);
            if (Math.hypot(cur.chunkX() - prev.chunkX(), cur.chunkZ() - prev.chunkZ()) >= 0.5) {
                out.add(cur);
            }
        }
        out.add(pts.getLast());
        return out;
    }

    private static double polylineLength(List<RoadPoint> pts) {
        double sum = 0.0;
        for (int i = 0; i < pts.size() - 1; i++) {
            sum += Math.hypot(
                    pts.get(i + 1).chunkX() - pts.get(i).chunkX(),
                    pts.get(i + 1).chunkZ() - pts.get(i).chunkZ()
            );
        }
        return sum;
    }

    private static String pairKey(String a, String b) {
        return a.compareTo(b) <= 0 ? (a + "|" + b) : (b + "|" + a);
    }

    private static double pointToSegmentDistance(
            double px, double pz, double x1, double z1, double x2, double z2
    ) {
        double dx = x2 - x1;
        double dz = z2 - z1;
        double lenSq = dx * dx + dz * dz;
        if (lenSq < 1e-6) {
            return Math.hypot(px - x1, pz - z1);
        }
        double t = Math.clamp(((px - x1) * dx + (pz - z1) * dz) / lenSq, 0.0, 1.0);
        return Math.hypot(px - (x1 + t * dx), pz - (z1 + t * dz));
    }

    static double deterministicAttitude(long worldSeed, String ownerPolity, String partnerPolity) {
        long h = mix64(
                worldSeed
                        ^ (ownerPolity.hashCode() * 0x9E3779B97F4A7C15L)
                        ^ (partnerPolity.hashCode() * 0xBF58476D1CE4E5B9L)
        );
        double roll = (h >>> 11) * (1.0 / (1L << 53));
        if (roll < 0.14) {
            return 0.0;
        }
        double spanRoll = (mix64(h ^ 0x31337L) >>> 11) * (1.0 / (1L << 53));
        return 0.25 + spanRoll * 0.70;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
