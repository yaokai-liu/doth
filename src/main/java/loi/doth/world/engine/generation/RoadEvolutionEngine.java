package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.engine.generation.config.EvolutionConfig;
import loi.doth.world.data.Settlement.SettlementLifecycle;
import loi.doth.world.data.Settlement.SettlementPoint;
import loi.doth.world.data.Road.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;

public final class RoadEvolutionEngine {

    private static final int MAX_ROADS_PER_SITE = 3;
    private static final int CHECKPOINT_INTERVAL = 20;
    private static final double ALT_ROUTE_PENALTY = 2.6;

    private RoadEvolutionEngine() {
    }

    /** 在初始据点上构建 Era 0 基础路网，供聚落迁徙与贸易分配查询 */
    public static List<RoadSegment> buildBaseRoadNetwork(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> points,
            EvolutionConfig ecoCfg
    ) {
        if (ecoCfg == null || ecoCfg.roads == null || points == null || points.size() < 2) {
            return List.of();
        }
        List<SettlementLifecycle> seeds = new ArrayList<>(points.size());
        for (SettlementPoint sp : points) {
            seeds.add(new SettlementLifecycle(sp, 0, 0, -1, List.of()));
        }
        return buildRoadsForEra(worldSeed, sampler, seeds, 0, ecoCfg);
    }

    /** 按全纪元轴构建道路网；同一地质检查点桶且存活据点不变时直接复用上一纪元路网 */
    public static Map<Integer, List<RoadSegment>> buildRoadsByEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int eraCount,
            EvolutionConfig ecoCfg
    ) {
        int safeEras = Math.max(1, eraCount);
        Map<Integer, List<RoadSegment>> roadsByEra = new HashMap<>(safeEras);
        String prevSignature = null;
        List<RoadSegment> prevRoads = List.of();

        for (int e = 0; e < safeEras; e++) {
            int geoBucket = (TerrainSimulator.DEFAULT_PREHISTORY_TICKS
                    + e * TerrainSimulator.DEFAULT_GEO_TICKS_PER_ERA) / CHECKPOINT_INTERVAL;
            StringBuilder sig = new StringBuilder();
            sig.append(geoBucket).append('|');
            for (SettlementLifecycle life : lifecycles) {
                if (life.isActiveAt(e)) {
                    sig.append(life.point().settlementId()).append(',');
                }
            }
            String curSig = sig.toString();
            if (curSig.equals(prevSignature)) {
                roadsByEra.put(e, prevRoads);
            } else {
                prevRoads = buildRoadsForEra(worldSeed, sampler, lifecycles, e, ecoCfg);
                prevSignature = curSig;
                roadsByEra.put(e, prevRoads);
            }
        }
        return roadsByEra;
    }

    /** 计算候选前哨点靠近现有道路网带来的迁徙概率加成 */
    public static double computeRoadMigrationBonus(
            BiomeSampler sampler,
            double targetX,
            double targetZ,
            int era,
            List<RoadSegment> roads,
            EvolutionConfig.RoadSettings roadCfg
    ) {
        if (roads == null || roads.isEmpty() || roadCfg == null) {
            return 0.0;
        }
        BiomeBand targetBiome = sampler.sampleChunkAtEra(
                (int) Math.floor(targetX),
                (int) Math.floor(targetZ),
                era
        );
        if (containsBiomeName(roadCfg.noMigrationBonusBiomes, targetBiome)) {
            return 0.0;
        }

        double nearest = Double.MAX_VALUE;
        for (RoadSegment r : roads) {
            if (r.builtEra() > era || r.waypoints().size() < 2) {
                continue;
            }
            List<RoadPoint> pts = r.waypoints();
            for (int i = 0; i < pts.size() - 1; i++) {
                RoadPoint a = pts.get(i);
                RoadPoint b = pts.get(i + 1);
                double d = pointToSegmentDistance(targetX, targetZ, a.x(), a.z(), b.x(), b.z());
                if (d < nearest) {
                    nearest = d;
                }
            }
        }
        if (nearest >= roadCfg.corridorChunks) {
            return 0.0;
        }
        double proximity = 1.0 - (nearest / roadCfg.corridorChunks);
        return proximity * roadCfg.maxMigrationBonus;
    }

    /** 判断两个不同政权在指定纪元是否已修通跨国商路 */
    public static boolean hasCrossPolityRoad(
            String polityA,
            String polityB,
            int era,
            List<RoadSegment> roads
    ) {
        if (polityA == null || polityB == null || polityA.equals(polityB) || roads == null) {
            return false;
        }
        for (RoadSegment r : roads) {
            if (!r.crossPolity() || r.builtEra() > era) {
                continue;
            }
            boolean matchForward = polityA.equals(r.fromPolityId()) && polityB.equals(r.toPolityId());
            boolean matchReverse = polityA.equals(r.toPolityId()) && polityB.equals(r.fromPolityId());
            if (matchForward || matchReverse) {
                return true;
            }
        }
        return false;
    }

    private static List<RoadSegment> buildRoadsForEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int era,
            EvolutionConfig ecoCfg
    ) {
        EvolutionConfig.RoadSettings roadCfg = ecoCfg.roads;
        if (roadCfg == null || lifecycles == null || lifecycles.size() < 2) {
            return List.of();
        }
        List<SettlementLifecycle> active = new ArrayList<>();
        for (SettlementLifecycle life : lifecycles) {
            if (life.isActiveAt(era)) {
                active.add(life);
            }
        }
        if (active.size() < 2) {
            return List.of();
        }

        double maxSpanSq = roadCfg.maxSpanChunks * roadCfg.maxSpanChunks;
        Map<String, RoadSegment> byKey = new LinkedHashMap<>();

        for (int i = 0; i < active.size(); i++) {
            SettlementLifecycle a = active.get(i);
            SettlementPoint pa = a.point();

            List<double[]> candidates = new ArrayList<>();
            for (int j = 0; j < active.size(); j++) {
                if (i == j) {
                    continue;
                }
                SettlementPoint pb = active.get(j).point();
                double dx = pb.chunkX() - pa.chunkX();
                double dz = pb.chunkZ() - pa.chunkZ();
                double dSq = dx * dx + dz * dz;
                if (dSq >= 16.0 && dSq <= maxSpanSq) {
                    candidates.add(new double[]{j, dSq});
                }
            }
            candidates.sort(Comparator.comparingDouble(c -> c[1]));

            int connected = 0;
            for (double[] cand : candidates) {
                if (connected >= MAX_ROADS_PER_SITE) {
                    break;
                }
                SettlementLifecycle b = active.get((int) cand[0]);
                SettlementPoint pb = b.point();
                String pairKey = roadPairKey(pa, pb);
                if (byKey.containsKey(pairKey)) {
                    connected++;
                    continue;
                }

                List<RoadPoint> primary = routeRoadAtEra(
                        sampler, pa.chunkX(), pa.chunkZ(), pb.chunkX(), pb.chunkZ(), era, roadCfg, null
                );
                if (primary.size() < 2) {
                    continue;
                }
                connected++;

                boolean crossPolity = !pa.polityId().equals(pb.polityId());
                double baseAttitude = crossPolity
                        ? SettlementEvolutionEngine.deterministicTradeAttitude(
                        worldSeed, pa.polityId(), pb.polityId(), ecoCfg.trade
                )
                        : 0.75;
                double roadBoost = crossPolity ? roadCfg.crossPolityAttitudeBonus : 0.25;
                double scaleAvg = 0.5 * (a.expansionFactorAt(era) + b.expansionFactorAt(era));
                double volume = Math.clamp((baseAttitude + roadBoost) * (0.45 + 0.55 * scaleAvg), 0.18, 1.0);

                String baseId = "RD_" + pa.settlementId() + "__" + pb.settlementId();
                byKey.put(pairKey, new RoadSegment(
                        baseId, pa.settlementId(), pb.settlementId(),
                        pa.polityId(), pb.polityId(), primary, era, crossPolity, volume
                ));

                if (primary.size() >= 6) {
                    List<RoadPoint> alt = routeRoadAtEra(
                            sampler, pa.chunkX(), pa.chunkZ(), pb.chunkX(), pb.chunkZ(), era, roadCfg, primary
                    );
                    if (alt.size() >= 2 && pathDivergesEnough(primary, alt, roadCfg.gridStepChunks * 2.5)) {
                        byKey.put(pairKey + "#alt", new RoadSegment(
                                baseId + "_alt", pa.settlementId(), pb.settlementId(),
                                pa.polityId(), pb.polityId(), alt, era, crossPolity,
                                Math.max(0.15, volume * 0.65)
                        ));
                    }
                }
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static List<RoadPoint> routeRoadAtEra(
            BiomeSampler sampler,
            double x1,
            double z1,
            double x2,
            double z2,
            int era,
            EvolutionConfig.RoadSettings roadCfg,
            List<RoadPoint> penalizedPath
    ) {
        BiomeBand startBiome = sampler.sampleChunkAtEra((int) Math.floor(x1), (int) Math.floor(z1), era);
        BiomeBand goalBiome = sampler.sampleChunkAtEra((int) Math.floor(x2), (int) Math.floor(z2), era);
        if (!Double.isFinite(roadBiomeStepCost(startBiome, roadCfg))
                || !Double.isFinite(roadBiomeStepCost(goalBiome, roadCfg))) {
            return List.of();
        }

        int step = Math.max(2, roadCfg.gridStepChunks);
        int sx = (int) Math.round(x1 / step);
        int sz = (int) Math.round(z1 / step);
        int gx = (int) Math.round(x2 / step);
        int gz = (int) Math.round(z2 / step);

        int pad = Math.min(roadCfg.searchPadCells, 6);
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

        boolean[] penalized = null;
        if (penalizedPath != null && penalizedPath.size() > 4) {
            penalized = new boolean[total];
            for (int i = 2; i < penalizedPath.size() - 2; i++) {
                RoadPoint pt = penalizedPath.get(i);
                int px = (int) Math.round(pt.x() / step) - minX;
                int pz = (int) Math.round(pt.z() / step) - minZ;
                if (px >= 0 && px < w && pz >= 0 && pz < h) {
                    penalized[pz * w + px] = true;
                }
            }
        }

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
        int maxExpanded = Math.clamp((int) (hypot * 18), 128, total);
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
                List<RoadPoint> path = new ArrayList<>(rev.size() + 2);
                path.add(new RoadPoint(x1, z1));
                for (int i = rev.size() - 1; i >= 0; i--) {
                    path.add(rev.get(i));
                }
                path.set(path.size() - 1, new RoadPoint(x2, z2));
                return path;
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
                    boolean sideA = Double.isFinite(
                            roadBiomeStepCost(sampler.sampleChunkAtEra((cx + d[0]) * step, cz * step, era), roadCfg)
                    );
                    boolean sideB = Double.isFinite(
                            roadBiomeStepCost(sampler.sampleChunkAtEra(cx * step, (cz + d[1]) * step, era), roadCfg)
                    );
                    if (!sideA && !sideB) {
                        continue;
                    }
                }
                int nextIdx = (nz - minZ) * w + (nx - minX);
                if (closed[nextIdx]) {
                    continue;
                }
                double terrainCost = cachedCost[nextIdx];
                if (terrainCost < 0.0) {
                    BiomeBand biome = sampler.sampleChunkAtEra(nx * step, nz * step, era);
                    terrainCost = roadBiomeStepCost(biome, roadCfg);
                    if (penalized != null && penalized[nextIdx] && Double.isFinite(terrainCost)) {
                        terrainCost *= ALT_ROUTE_PENALTY;
                    }
                    cachedCost[nextIdx] = terrainCost;
                }
                if (!Double.isFinite(terrainCost)) {
                    if (nextIdx != goalIdx) {
                        continue;
                    }
                    terrainCost = roadCfg.endpointFallbackCost;
                }
                double moveLen = (d[0] != 0 && d[1] != 0) ? 1.4142135623730951 : 1.0;
                double tentativeG = cur.g() + moveLen * terrainCost;
                if (tentativeG < gScore[nextIdx]) {
                    cameFrom[nextIdx] = curIdx;
                    gScore[nextIdx] = tentativeG;
                    open.add(new Node(nextIdx, tentativeG, tentativeG + Math.hypot(gx - nx, gz - nz)));
                }
            }
        }
        return List.of();
    }

    private static boolean pathDivergesEnough(List<RoadPoint> a, List<RoadPoint> b, double minMidShift) {
        RoadPoint midA = a.get(a.size() / 2);
        RoadPoint midB = b.get(b.size() / 2);
        return Math.hypot(midA.x() - midB.x(), midA.z() - midB.z()) >= minMidShift;
    }

    private static String roadPairKey(SettlementPoint a, SettlementPoint b) {
        String ka = a.settlementId() + "@" + Math.round(a.chunkX()) + "," + Math.round(a.chunkZ());
        String kb = b.settlementId() + "@" + Math.round(b.chunkX()) + "," + Math.round(b.chunkZ());
        return ka.compareTo(kb) <= 0 ? (ka + "|" + kb) : (kb + "|" + ka);
    }

    private static double pointToSegmentDistance(
            double px,
            double pz,
            double x1,
            double z1,
            double x2,
            double z2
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

    private static boolean containsBiomeName(List<String> list, BiomeBand biome) {
        if (list == null || biome == null) {
            return false;
        }
        String target = biome.name();
        for (String item : list) {
            if (item != null && item.trim().toUpperCase(Locale.ROOT).equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static double roadBiomeStepCost(BiomeBand biome, EvolutionConfig.RoadSettings roadCfg) {
        if (containsBiomeName(roadCfg.blockedBiomes, biome)) {
            return Double.POSITIVE_INFINITY;
        }
        String target = biome.name();
        for (Map.Entry<String, Double> entry : roadCfg.biomeStepCosts.entrySet()) {
            if (entry.getKey() != null
                    && entry.getKey().trim().toUpperCase(Locale.ROOT).equals(target)) {
                return entry.getValue();
            }
        }
        return roadCfg.defaultStepCost;
    }
}
