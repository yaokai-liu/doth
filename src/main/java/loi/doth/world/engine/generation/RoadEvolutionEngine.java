package loi.doth.world.engine.generation;

import loi.doth.config.EvolutionConfig;
import loi.doth.world.data.Geography.TerrainParams;
import loi.doth.world.data.Road.*;
import loi.doth.world.data.Settlement.SettlementLifecycle;
import loi.doth.world.data.Settlement.SettlementPoint;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

public final class RoadEvolutionEngine {

    private static final int MAX_ROADS_PER_SITE = 3;
    private static final int CHECKPOINT_INTERVAL = 20;
    private static final double ALT_ROUTE_PENALTY = 2.6;
    private static final double SCARCITY_WEIGHT_PER_KIND = 0.75;
    private static final double SCARCITY_SPAN_MULTIPLIER = 1.8;
    private static final double SCARCITY_VOLUME_BONUS = 0.12;
    public static final boolean DEFAULT_ENABLE_ALT_ROUTES = false;
    private static final ConcurrentHashMap<String, List<RoadSegment>> LAZY_ERA_ROADS = new ConcurrentHashMap<>();
    private static final double GRAFT_MAX_DIST_CHUNKS = 10.0;
    private static final double GRAFT_PARALLEL_COS = 0.75; // 约 <= 41° 视为平行同向/反向
    private static final double EXISTING_ROAD_COST_FACTOR = 0.18;
    private static final double OBSOLETE_DIAMETER_MARGIN = 0.96;

    private RoadEvolutionEngine() {
    }

    /** 在初始据点上构建 Era 0 基础路网，供聚落迁徙与贸易分配查询 */
    public static List<RoadSegment> buildBaseRoadNetwork(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> points,
            EvolutionConfig ecoCfg
    ) {
        return buildBaseRoadNetwork(
                worldSeed,
                sampler,
                points,
                ecoCfg,
                ResourceCatalog.defaults(),
                DEFAULT_ENABLE_ALT_ROUTES
        );
    }

    public static List<RoadSegment> buildBaseRoadNetwork(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> points,
            EvolutionConfig ecoCfg,
            boolean enableAltRoutes
    ) {
        return buildBaseRoadNetwork(
                worldSeed,
                sampler,
                points,
                ecoCfg,
                ResourceCatalog.defaults(),
                enableAltRoutes
        );
    }

    public static List<RoadSegment> buildBaseRoadNetwork(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> points,
            EvolutionConfig ecoCfg,
            ResourceCatalog resourceCatalog,
            boolean enableAltRoutes
    ) {
        if (ecoCfg == null || ecoCfg.roads == null || points == null || points.size() < 2) {
            return List.of();
        }
        ResourceCatalog catalog = resourceCatalog != null ? resourceCatalog : ResourceCatalog.defaults();
        List<SettlementLifecycle> seeds = new ArrayList<>(points.size());
        for (SettlementPoint sp : points) {
            seeds.add(new SettlementLifecycle(sp, 0, 0, -1, List.of()));
        }
        return buildRoadsForEra(worldSeed, sampler, seeds, 0, ecoCfg, catalog, enableAltRoutes);
    }

    /** 按全纪元轴并行构建道路网；同一地质检查点桶且存活据点不变时直接复用结果 */
    public static Map<Integer, List<RoadSegment>> buildRoadsByEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int eraCount,
            EvolutionConfig ecoCfg
    ) {
        return buildRoadsByEra(
                worldSeed,
                sampler,
                lifecycles,
                eraCount,
                ecoCfg,
                ResourceCatalog.defaults(),
                DEFAULT_ENABLE_ALT_ROUTES
        );
    }

    public static Map<Integer, List<RoadSegment>> buildRoadsByEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int eraCount,
            EvolutionConfig ecoCfg,
            boolean enableAltRoutes
    ) {
        return buildRoadsByEra(
                worldSeed,
                sampler,
                lifecycles,
                eraCount,
                ecoCfg,
                ResourceCatalog.defaults(),
                enableAltRoutes
        );
    }

    public static Map<Integer, List<RoadSegment>> buildRoadsByEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int eraCount,
            EvolutionConfig ecoCfg,
            ResourceCatalog resourceCatalog,
            boolean enableAltRoutes
    ) {
        int safeEras = Math.max(1, eraCount);
        ResourceCatalog catalog = resourceCatalog != null ? resourceCatalog : ResourceCatalog.defaults();
        Map<String, Integer> uniqueEraBySig = new LinkedHashMap<>();
        List<String> sigByEra = new ArrayList<>(safeEras);

        TerrainParams tp = TerrainSimulator.activeParams();
        int preTicks = tp.prehistoryTicks();
        int ticksPerEra = tp.geoTicksPerEra();
        int checkpointInterval = tp.checkpointInterval();

        for (int e = 0; e < safeEras; e++) {
            int geoBucket = (preTicks + e * ticksPerEra) / checkpointInterval;
            StringBuilder sig = new StringBuilder(128);
            sig.append(geoBucket).append('|');
            for (SettlementLifecycle life : lifecycles) {
                if (life.isActiveAt(e)) {
                    sig.append(life.point().settlementId()).append(',');
                }
            }
            String curSig = sig.toString();
            sigByEra.add(curSig);
            uniqueEraBySig.putIfAbsent(curSig, e);
        }

        Map<String, List<RoadSegment>> computed = new ConcurrentHashMap<>();
        uniqueEraBySig.entrySet().parallelStream().forEach(entry -> computed.put(
                entry.getKey(),
                buildRoadsForEra(
                        worldSeed,
                        sampler,
                        lifecycles,
                        entry.getValue(),
                        ecoCfg,
                        catalog,
                        enableAltRoutes
                )
        ));

        Map<Integer, List<RoadSegment>> roadsByEra = new HashMap<>(safeEras);
        for (int e = 0; e < safeEras; e++) {
            roadsByEra.put(e, computed.getOrDefault(sigByEra.get(e), List.of()));
        }
        return roadsByEra;
    }

    public static List<RoadSegment> getOrBuildRoadsAtEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int era,
            EvolutionConfig ecoCfg
    ) {
        TerrainParams tp = TerrainSimulator.activeParams();
        int geoBucket = (tp.prehistoryTicks() + Math.max(0, era) * tp.geoTicksPerEra())
                / tp.checkpointInterval();
        StringBuilder sig = new StringBuilder(160);
        sig.append(worldSeed).append('|').append(geoBucket).append('|');
        for (SettlementLifecycle life : lifecycles) {
            if (life.isActiveAt(era)) {
                sig.append(life.point().settlementId()).append(',');
            }
        }
        String key = sig.toString();
        return LAZY_ERA_ROADS.computeIfAbsent(
                key,
                k -> buildRoadsForEra(
                        worldSeed,
                        sampler,
                        lifecycles,
                        era,
                        ecoCfg,
                        ResourceCatalog.defaults(),
                        DEFAULT_ENABLE_ALT_ROUTES
                )
        );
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
            EvolutionConfig ecoCfg,
            ResourceCatalog catalog,
            boolean enableAltRoutes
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

        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long[] siteMask = new long[active.size()];
        Map<String, Long> polityMask = new HashMap<>();
        for (int i = 0; i < active.size(); i++) {
            SettlementPoint sp = active.get(i).point();
            long mask = ChunkFieldSampler.sampleLocalResourceMask(
                    geoSeed,
                    sampler,
                    (int) Math.floor(sp.chunkX()),
                    (int) Math.floor(sp.chunkZ()),
                    era,
                    catalog
            );
            siteMask[i] = mask;
            polityMask.merge(sp.polityId(), mask, (m1, m2) -> m1 | m2);
        }

        double[] biomeLut = buildBiomeCostLut(roadCfg);
        double maxSpan = roadCfg.maxSpanChunks;
        double maxSpanSq = maxSpan * maxSpan;
        double tradeMaxSpan = maxSpan * SCARCITY_SPAN_MULTIPLIER;
        double tradeMaxSpanSq = tradeMaxSpan * tradeMaxSpan;
        Map<String, RoadSegment> byKey = new LinkedHashMap<>();

        for (int i = 0; i < active.size(); i++) {
            SettlementLifecycle a = active.get(i);
            SettlementPoint pa = a.point();
            long ownPolityResources = polityMask.getOrDefault(pa.polityId(), siteMask[i]);

            List<double[]> candidates = new ArrayList<>();
            for (int j = 0; j < active.size(); j++) {
                if (i == j) {
                    continue;
                }
                SettlementPoint pb = active.get(j).point();
                double dx = pb.chunkX() - pa.chunkX();
                double dz = pb.chunkZ() - pa.chunkZ();
                double dSq = dx * dx + dz * dz;
                if (dSq < 16.0 || dSq > tradeMaxSpanSq) {
                    continue;
                }
                long targetPolityResources = polityMask.getOrDefault(pb.polityId(), siteMask[j]);
                int missingFromA = Long.bitCount((~ownPolityResources) & siteMask[j]);
                int missingFromB = Long.bitCount((~targetPolityResources) & siteMask[i]);
                int mutualMissing = missingFromA + missingFromB;
                if (mutualMissing == 0 && dSq > maxSpanSq) {
                    continue;
                }
                double dist = Math.sqrt(dSq);
                double effectiveCost = dist / (1.0 + missingFromA * SCARCITY_WEIGHT_PER_KIND + missingFromB * 0.35);
                candidates.add(new double[]{j, effectiveCost, missingFromA});
            }
            candidates.sort(Comparator.comparingDouble(c -> c[1]));

            int connected = 0;
            for (double[] cand : candidates) {
                if (connected >= MAX_ROADS_PER_SITE) {
                    break;
                }
                int targetIdx = (int) cand[0];
                int missingKinds = (int) cand[2];
                SettlementLifecycle b = active.get(targetIdx);
                SettlementPoint pb = b.point();
                String pairKey = roadPairKey(pa, pb);
                if (byKey.containsKey(pairKey)) {
                    connected++;
                    continue;
                }

                List<RoadSegment> existingRoads = new ArrayList<>(byKey.values());
                List<RoadPoint> rawPrimary = routeRoadAtEra(
                        sampler,
                        pa.chunkX(),
                        pa.chunkZ(),
                        pb.chunkX(),
                        pb.chunkZ(),
                        era,
                        roadCfg,
                        biomeLut,
                        missingKinds > 0,
                        null,
                        existingRoads
                );
                List<RoadPoint> primary = graftOntoExistingRoads(rawPrimary, existingRoads);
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
                double scarcityBoost = missingKinds * SCARCITY_VOLUME_BONUS;
                double scaleAvg = 0.5 * (a.expansionFactorAt(era) + b.expansionFactorAt(era));
                double volume = Math.clamp(
                        (baseAttitude + roadBoost + scarcityBoost) * (0.45 + 0.55 * scaleAvg),
                        0.18,
                        1.0
                );

                String baseId = "RD_" + pa.settlementId() + "__" + pb.settlementId();
                byKey.put(pairKey, new RoadSegment(
                        baseId, pa.settlementId(), pb.settlementId(),
                        pa.polityId(), pb.polityId(), primary, era, crossPolity, volume
                ));

                if (enableAltRoutes && primary.size() >= 6) {
                    List<RoadPoint> alt = routeRoadAtEra(
                            sampler,
                            pa.chunkX(),
                            pa.chunkZ(),
                            pb.chunkX(),
                            pb.chunkZ(),
                            era,
                            roadCfg,
                            biomeLut,
                            missingKinds > 0,
                            primary,
                            null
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
            double[] biomeLut,
            boolean scarceResourceRoute,
            List<RoadPoint> penalizedPath,
            List<RoadSegment> existingRoads
    ) {
        BiomeBand startBiome = sampler.sampleChunkAtEra((int) Math.floor(x1), (int) Math.floor(z1), era);
        BiomeBand goalBiome = sampler.sampleChunkAtEra((int) Math.floor(x2), (int) Math.floor(z2), era);
        if (!Double.isFinite(biomeLut[startBiome.ordinal()])
                || !Double.isFinite(biomeLut[goalBiome.ordinal()])) {
            return List.of();
        }

        int step = Math.max(2, roadCfg.gridStepChunks);
        int sx = (int) Math.round(x1 / step);
        int sz = (int) Math.round(z1 / step);
        int gx = (int) Math.round(x2 / step);
        int gz = (int) Math.round(z2 / step);

        int pad = Math.min(roadCfg.searchPadCells, scarceResourceRoute ? 10 : 6);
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

        boolean[] onExistingRoad = markExistingRoadCells(existingRoads, minX, minZ, w, h, step);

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
        int budgetFactor = scarceResourceRoute ? 28 : 18;
        int maxExpanded = Math.clamp((int) (hypot * budgetFactor), 128, total);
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
                    int sideAIdx = (cz - minZ) * w + ((cx + d[0]) - minX);
                    int sideBIdx = ((cz + d[1]) - minZ) * w + (cx - minX);
                    double sideACost = cachedStepCost(
                            sampler, cachedCost, sideAIdx, cx + d[0], cz, step, era,
                            biomeLut, penalized, onExistingRoad
                    );
                    double sideBCost = cachedStepCost(
                            sampler, cachedCost, sideBIdx, cx, cz + d[1], step, era,
                            biomeLut, penalized, onExistingRoad
                    );
                    if (!Double.isFinite(sideACost) && !Double.isFinite(sideBCost)) {
                        continue;
                    }
                }
                int nextIdx = (nz - minZ) * w + (nx - minX);
                if (closed[nextIdx]) {
                    continue;
                }
                double terrainCost = cachedStepCost(
                        sampler, cachedCost, nextIdx, nx, nz, step, era,
                        biomeLut, penalized, onExistingRoad
                );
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

    private static double cachedStepCost(
            BiomeSampler sampler,
            double[] cachedCost,
            int idx,
            int gx,
            int gz,
            int step,
            int era,
            double[] biomeLut,
            boolean[] penalized,
            boolean[] onExistingRoad
    ) {
        double cost = cachedCost[idx];
        if (cost < 0.0) {
            BiomeBand biome = sampler.sampleChunkAtEra(gx * step, gz * step, era);
            cost = biomeLut[biome.ordinal()];
            if (Double.isFinite(cost)) {
                if (onExistingRoad != null && onExistingRoad[idx]) {
                    cost *= EXISTING_ROAD_COST_FACTOR;
                }
                if (penalized != null && penalized[idx]) {
                    cost *= ALT_ROUTE_PENALTY;
                }
            }
            cachedCost[idx] = cost;
        }
        return cost;
    }

    private static boolean[] markExistingRoadCells(
            List<RoadSegment> existingRoads,
            int minX,
            int minZ,
            int w,
            int h,
            int step
    ) {
        if (existingRoads == null || existingRoads.isEmpty()) {
            return null;
        }
        boolean[] mask = new boolean[w * h];
        for (RoadSegment road : existingRoads) {
            List<RoadPoint> pts = road.waypoints();
            for (int i = 0; i < pts.size() - 1; i++) {
                RoadPoint a = pts.get(i);
                RoadPoint b = pts.get(i + 1);
                int samples = Math.max(1, (int) Math.ceil(Math.hypot(b.x() - a.x(), b.z() - a.z()) / step));
                for (int s = 0; s <= samples; s++) {
                    double t = s / (double) samples;
                    int gx = (int) Math.round((a.x() + (b.x() - a.x()) * t) / step) - minX;
                    int gz = (int) Math.round((a.z() + (b.z() - a.z()) * t) / step) - minZ;
                    if (gx >= 0 && gx < w && gz >= 0 && gz < h) {
                        mask[gz * w + gx] = true;
                    }
                }
            }
        }
        return mask;
    }

    /** 将与已有道路近似平行且距离 < 10 区块的路段嫁接到现有道路上，保留两端聚落锚点 */
    private static List<RoadPoint> graftOntoExistingRoads(
            List<RoadPoint> path,
            List<RoadSegment> existingRoads
    ) {
        if (path == null || path.size() < 3 || existingRoads == null || existingRoads.isEmpty()) {
            return path;
        }
        List<RoadPoint> snapped = new ArrayList<>(path.size());
        snapped.add(path.getFirst());
        RoadSegment lockedRoad = null;

        for (int i = 1; i < path.size() - 1; i++) {
            RoadPoint prev = path.get(i - 1);
            RoadPoint cur = path.get(i);
            RoadPoint next = path.get(i + 1);
            double tx = next.x() - prev.x();
            double tz = next.z() - prev.z();
            double tLen = Math.hypot(tx, tz);
            if (tLen < 1e-6) {
                snapped.add(cur);
                continue;
            }
            double ux = tx / tLen;
            double uz = tz / tLen;

            RoadPoint graftTarget = null;
            if (lockedRoad != null) {
                graftTarget = findParallelSnapPoint(lockedRoad, cur, ux, uz, GRAFT_MAX_DIST_CHUNKS);
                if (graftTarget == null) {
                    lockedRoad = null;
                }
            }
            if (graftTarget == null) {
                double bestDist = GRAFT_MAX_DIST_CHUNKS;
                for (RoadSegment road : existingRoads) {
                    RoadPoint candidate = findParallelSnapPoint(road, cur, ux, uz, bestDist);
                    if (candidate != null) {
                        double d = Math.hypot(cur.x() - candidate.x(), cur.z() - candidate.z());
                        if (d < bestDist) {
                            bestDist = d;
                            graftTarget = candidate;
                            lockedRoad = road;
                        }
                    }
                }
            }
            snapped.add(graftTarget != null ? graftTarget : cur);
        }

        snapped.add(path.getLast());
        return dedupeConsecutivePoints(snapped);
    }

    private static RoadPoint findParallelSnapPoint(
            RoadSegment road,
            RoadPoint cur,
            double ux,
            double uz,
            double maxDist
    ) {
        double bestDist = maxDist;
        RoadPoint best = null;
        List<RoadPoint> rPts = road.waypoints();
        for (int j = 0; j < rPts.size() - 1; j++) {
            RoadPoint a = rPts.get(j);
            RoadPoint b = rPts.get(j + 1);
            double sx = b.x() - a.x();
            double sz = b.z() - a.z();
            double sLenSq = sx * sx + sz * sz;
            if (sLenSq < 1e-6) {
                continue;
            }
            double sLen = Math.sqrt(sLenSq);
            if (Math.abs((ux * sx + uz * sz) / sLen) < GRAFT_PARALLEL_COS) {
                continue;
            }
            double proj = Math.clamp(((cur.x() - a.x()) * sx + (cur.z() - a.z()) * sz) / sLenSq, 0.0, 1.0);
            double px = a.x() + proj * sx;
            double pz = a.z() + proj * sz;
            double d = Math.hypot(cur.x() - px, cur.z() - pz);
            if (d < bestDist) {
                bestDist = d;
                best = new RoadPoint(px, pz);
            }
        }
        return best;
    }

    private static List<RoadPoint> dedupeConsecutivePoints(List<RoadPoint> pts) {
        if (pts.size() <= 2) {
            return pts;
        }
        List<RoadPoint> out = new ArrayList<>(pts.size());
        out.add(pts.getFirst());
        for (int i = 1; i < pts.size() - 1; i++) {
            RoadPoint prev = out.getLast();
            RoadPoint cur = pts.get(i);
            if (Math.hypot(cur.x() - prev.x(), cur.z() - prev.z()) >= 0.5) {
                out.add(cur);
            }
        }
        out.add(pts.getLast());
        return out;
    }

    private static double[] buildBiomeCostLut(EvolutionConfig.RoadSettings roadCfg) {
        BiomeBand[] bands = BiomeBand.values();
        double[] lut = new double[bands.length];
        for (int i = 0; i < bands.length; i++) {
            lut[i] = roadBiomeStepCost(bands[i], roadCfg);
        }
        return lut;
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

    public static void clearLazyRoadCache() {
        LAZY_ERA_ROADS.clear();
    }
}
