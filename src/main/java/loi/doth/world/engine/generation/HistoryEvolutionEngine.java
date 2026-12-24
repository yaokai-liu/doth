package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.engine.generation.ChunkFieldSampler.ResourceDeposit;
import loi.doth.world.engine.generation.PhonologyGenerator.BiomeStyle;
import loi.doth.world.engine.generation.PhonologyGenerator.Phonology;
import loi.doth.world.engine.generation.SettlementEvaluator.SettlementFieldParams;
import loi.doth.world.engine.generation.SettlementEvaluator.SettlementPoint;
import loi.doth.world.engine.generation.WorldSpaceGenerator.GeneratedWorldSpace;
import loi.doth.world.engine.generation.config.CultureGenConfig;
import loi.doth.world.engine.generation.config.EvolutionConfig;
import loi.doth.world.engine.generation.config.FigureGenConfig;
import loi.doth.world.model.data.Culture;
import loi.doth.world.model.data.Figure;
import loi.doth.world.model.data.HistoryEvent;
import loi.doth.world.model.data.Polity;
import loi.doth.world.model.data.WorldSpaceSnapshot.Settlement;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.BiFunction;

public final class HistoryEvolutionEngine {

    private static final int MIN_STEPS_BETWEEN_ERAS = 4;
    private static final int MAX_STEPS_WITHOUT_EVENT = 18;
    private static final double POLITY_RISE_SCALE_THRESHOLD = 1.15;
    private static final double FIGURE_RISE_RENOWN = 75.0;
    private static final double FIGURE_FALL_RENOWN = 5.0;
    private static final int FIGURE_MAX_TENURE_STEPS = 14;
    private static final int FIGURE_SUCCESSION_COOLDOWN_STEPS = 6;
    private static final double STEP_DEPLETION_SCALE = 0.25;
    private static final double STEP_DECAY_SCALE = 0.30;
    private static final int COLLAPSE_GRACE_STEPS = 8;
    private static final int MAX_ROADS_PER_SITE = 3;
    private static final double LOCAL_NEIGHBOR_RADIUS_CHUNKS = 256.0;

    /** 单个据点在某个纪元的供需与规模快照 */
    public record EraSiteMetrics(
            int era,
            double population,
            double techLevel,
            double perCapitaAvailable,
            double perCapitaConsumption,
            double carryingCapacity,
            boolean contracting,
            boolean discoveredNewResource,
            double scaleFactor
    ) {
    }

    /** 带有逐纪元供需轨迹的聚落生命周期 */
    public record SettlementLifecycle(
            SettlementPoint point,
            int foundedEra,
            int peakEra,
            int collapsedEra,
            List<EraSiteMetrics> eraMetrics
    ) {
        public boolean isActiveAt(int era) {
            if (era < foundedEra || (collapsedEra != -1 && era > collapsedEra)) {
                return false;
            }
            EraSiteMetrics m = metricsAt(era);
            return m == null || m.population() >= 1.0;
        }

        public double expansionFactorAt(int era) {
            EraSiteMetrics m = metricsAt(era);
            return m != null ? m.scaleFactor() : 0.0;
        }

        public EraSiteMetrics metricsAt(int era) {
            int idx = era - foundedEra;
            if (eraMetrics == null || idx < 0 || idx >= eraMetrics.size()) {
                return null;
            }
            return eraMetrics.get(idx);
        }
    }

    /** 单个区块在指定纪元下的存活政权与文化归属 */
    public record ChunkEraState(
            BiomeBand biome,
            SettlementLifecycle activePolity,
            SettlementLifecycle culturalPresence
    ) {
    }

    /** 演化过程中产生的文化记录（含母文化血缘与活跃起始纪元） */
    public record EvolvedCulture(
            String cultureId,
            String parentCultureId,
            int originEra,
            Culture culture
    ) {
    }

    /** 演化过程中产生的历史人物记录（绑定诞生纪元与关联事件） */
    public record EvolvedFigure(
            int era,
            String polityId,
            String cultureId,
            String linkedEventType,
            Figure figure
    ) {
    }

    /** 道路折线路径点 */
    public record RoadPoint(double x, double z) {
    }

    /** 绕过特殊群系后的折线道路 */
    public record RoadSegment(
            String roadId,
            String fromSettlementId,
            String toSettlementId,
            String fromPolityId,
            String toPolityId,
            List<RoadPoint> waypoints,
            int builtEra,
            boolean crossPolity
    ) {
    }

    /** 窗口内 Polity、Culture 演化、道路网与关联 Figure 的汇总结果 */
    public record EvolutionBundle(
            List<SettlementLifecycle> lifecycles,
            Map<String, EvolvedCulture> culturesById,
            List<EvolvedFigure> figures,
            List<RoadSegment> roads
    ) {
        public EvolutionBundle(
                List<SettlementLifecycle> lifecycles,
                Map<String, EvolvedCulture> culturesById,
                List<EvolvedFigure> figures
        ) {
            this(lifecycles, culturesById, figures, List.of());
        }
    }

    private record EraMilestone(
            int era,
            String eventType,
            String description
    ) {
    }

    private record EventDrivenTimeline(
            int foundedEra,
            int peakEra,
            int collapsedEra,
            List<EraSiteMetrics> eraMetrics,
            List<EraMilestone> milestones
    ) {
    }

    private record LineageResult(
            List<SettlementLifecycle> lifecycles,
            Map<String, EvolvedCulture> cultures,
            List<EvolvedFigure> figures
    ) {
    }

    private HistoryEvolutionEngine() {
    }

    /** 基于 WorldSpaceGenerator 已落盘的初始世界状态继续演化（不重复播种） */
    public static EvolutionBundle evolveFromInitialSpace(
            long worldSeed,
            BiomeSampler sampler,
            GeneratedWorldSpace initialSpace,
            int eraCount,
            SettlementFieldParams params
    ) {
        int safeEras = Math.max(1, eraCount);
        EvolutionConfig ecoCfg = EvolutionConfig.loadStrict();
        CultureGenConfig cultureCfg = CultureGenConfig.loadStrict();
        FigureGenConfig figureCfg = FigureGenConfig.loadStrict();

        List<SettlementLifecycle> lifecycles = new ArrayList<>();
        Map<String, EvolvedCulture> culturesById = new LinkedHashMap<>();
        List<EvolvedFigure> figures = new ArrayList<>();
        Map<String, List<RoadPoint>> pathCache = new HashMap<>();

        for (Culture c : initialSpace.cultures()) {
            culturesById.putIfAbsent(c.name(), new EvolvedCulture(c.name(), null, 0, c));
        }

        List<SettlementPoint> initialPoints = new ArrayList<>();
        for (Settlement s : initialSpace.snapshot().settlements()) {
            if (!s.active()) {
                continue;
            }
            int cx = (int) Math.floor(s.x());
            int cz = (int) Math.floor(s.y());
            BiomeBand biome = sampler.sampleChunk(cx, cz);
            long pointSeed = SeedUtils.mix64(
                    worldSeed ^ (s.settlementId().hashCode() * 0x9E3779B97F4A7C15L)
            );
            initialPoints.add(new SettlementPoint(
                    s.settlementId(),
                    s.ownerPolityId(),
                    s.cultureId(),
                    cx,
                    cz,
                    s.x(),
                    s.y(),
                    biome,
                    biome.preferredStyle(),
                    pointSeed
            ));
        }

        List<RoadSegment> baseRoads = buildBaseRoadNetwork(sampler, initialPoints, ecoCfg.roads, pathCache);

        List<LineageResult> perOrigin = initialPoints.parallelStream()
                .map(origin -> {
                    List<SettlementLifecycle> localLifecycles = new ArrayList<>();
                    Map<String, EvolvedCulture> localCultures = new LinkedHashMap<>();
                    List<EvolvedFigure> localFigures = new ArrayList<>();
                    evolveOriginLineage(
                            worldSeed,
                            sampler,
                            origin,
                            initialPoints,
                            baseRoads,
                            0,
                            safeEras,
                            params,
                            ecoCfg,
                            cultureCfg,
                            figureCfg,
                            localLifecycles,
                            localCultures,
                            localFigures
                    );
                    return new LineageResult(localLifecycles, localCultures, localFigures);
                })
                .toList();

        for (LineageResult part : perOrigin) {
            lifecycles.addAll(part.lifecycles());
            part.cultures().forEach(culturesById::putIfAbsent);
            figures.addAll(part.figures());
        }

        List<RoadSegment> finalRoads = buildRoadNetwork(sampler, lifecycles, ecoCfg.roads, pathCache);
        return new EvolutionBundle(lifecycles, culturesById, figures, finalRoads);
    }

    /** 统一查询窗口内的 Polity 生命周期、Culture 演化分支、道路网以及关联 Figure */
    public static EvolutionBundle evolveWindow(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            int eraCount,
            SettlementFieldParams params
    ) {
        int safeEras = Math.max(1, eraCount);
        int driftPad = 96;
        EvolutionConfig ecoCfg = EvolutionConfig.loadStrict();
        CultureGenConfig cultureCfg = CultureGenConfig.loadStrict();
        FigureGenConfig figureCfg = FigureGenConfig.loadStrict();

        List<SettlementPoint> points = SettlementEvaluator.querySettlementsInChunkBox(
                worldSeed,
                sampler,
                minChunkX - driftPad,
                minChunkZ - driftPad,
                maxChunkX + driftPad,
                maxChunkZ + driftPad,
                params
        );

        Map<String, List<RoadPoint>> pathCache = new HashMap<>();
        List<RoadSegment> baseRoads = buildBaseRoadNetwork(sampler, points, ecoCfg.roads, pathCache);
        List<SettlementLifecycle> lifecycles = new ArrayList<>();
        Map<String, EvolvedCulture> culturesById = new LinkedHashMap<>();
        List<EvolvedFigure> figures = new ArrayList<>();

        List<LineageResult> perOrigin = points.parallelStream()
                .map(origin -> {
                    long baseSeed = SeedUtils.mix64(origin.seed() ^ 0x6A09E667F3BCC908L);
                    int initialEra = ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 1L)) < 0.45
                            ? 0
                            : 1 + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 2L)) * 8);
                    List<SettlementLifecycle> localLifecycles = new ArrayList<>();
                    Map<String, EvolvedCulture> localCultures = new LinkedHashMap<>();
                    List<EvolvedFigure> localFigures = new ArrayList<>();
                    evolveOriginLineage(
                            worldSeed,
                            sampler,
                            origin,
                            points,
                            baseRoads,
                            initialEra,
                            safeEras,
                            params,
                            ecoCfg,
                            cultureCfg,
                            figureCfg,
                            localLifecycles,
                            localCultures,
                            localFigures
                    );
                    return new LineageResult(localLifecycles, localCultures, localFigures);
                })
                .toList();

        for (LineageResult part : perOrigin) {
            lifecycles.addAll(part.lifecycles());
            part.cultures().forEach(culturesById::putIfAbsent);
            figures.addAll(part.figures());
        }

        List<RoadSegment> finalRoads = buildRoadNetwork(sampler, lifecycles, ecoCfg.roads, pathCache);
        return new EvolutionBundle(lifecycles, culturesById, figures, finalRoads);
    }

    /** 兼容只需要生命周期列表的调用方 */
    public static List<SettlementLifecycle> querySettlementLifecyclesInChunkBox(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            int eraCount,
            SettlementFieldParams params
    ) {
        return evolveWindow(worldSeed, sampler, minChunkX, minChunkZ, maxChunkX, maxChunkZ, eraCount, params)
                .lifecycles();
    }

    /** 计算任意区块在指定纪元下的存活政权与文化残留归属（含包夹吞并） */
    public static ChunkEraState sampleEraStateAtChunk(
            long geoSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> nearbyLifecycles,
            int chunkX,
            int chunkZ,
            int era,
            SettlementFieldParams params
    ) {
        BiomeBand biome = sampler.sampleChunk(chunkX, chunkZ);
        double wx = chunkX + 0.5 + ChunkFieldSampler.warpCoord(geoSeed, chunkX, chunkZ, true);
        double wz = chunkZ + 0.5 + ChunkFieldSampler.warpCoord(geoSeed, chunkX, chunkZ, false);

        SettlementLifecycle bestActive = null;
        double bestActiveInfluence = 0.0;
        SettlementLifecycle bestCultural = null;
        double bestCulturalInfluence = 0.0;

        Map<String, Double> combinedPolityInfluence = new HashMap<>();
        Map<String, SettlementLifecycle> repByPolity = new HashMap<>();

        for (SettlementLifecycle life : nearbyLifecycles) {
            double expansion = life.expansionFactorAt(era);
            if (expansion <= 0.0) {
                continue;
            }
            SettlementPoint sp = life.point();
            double dist = Math.hypot(wx - sp.chunkX(), wz - sp.chunkZ());
            double growthScale = params.initialInfluenceFactor()
                    + (1.0 - params.initialInfluenceFactor()) * (expansion / 1.55);
            double effDist = (dist * ChunkFieldSampler.biomeCostMultiplier(sp.style(), biome))
                    / Math.max(0.18, growthScale);
            double norm = effDist / params.influenceScaleChunks();
            double influence = 1.0 / (1.0 + norm * norm);

            if (influence > bestCulturalInfluence) {
                bestCulturalInfluence = influence;
                bestCultural = life;
            }
            if (life.isActiveAt(era)) {
                String pid = sp.polityId();
                double prev = combinedPolityInfluence.getOrDefault(pid, 0.0);
                double merged = Math.max(prev, influence) + 0.35 * Math.min(prev, influence);
                combinedPolityInfluence.put(pid, merged);
                if (!repByPolity.containsKey(pid) || influence >= prev) {
                    repByPolity.put(pid, life);
                }
                if (merged > bestActiveInfluence) {
                    bestActiveInfluence = merged;
                    bestActive = repByPolity.get(pid);
                }
            }
        }

        SettlementLifecycle polity = (bestActive != null && bestActiveInfluence >= params.minClaimThreshold())
                ? bestActive
                : null;
        if (polity != null) {
            SettlementLifecycle annexer = findEncirclingPolity(polity, nearbyLifecycles, era);
            if (annexer != null) {
                polity = annexer;
            }
        }

        SettlementLifecycle culture = (bestCultural != null && bestCulturalInfluence >= params.minClaimThreshold())
                ? bestCultural
                : null;
        return new ChunkEraState(biome, polity, culture);
    }

    /** 同势力 / 跨势力资源共享分配 */
    public static double computeSharedResourceSupply(
            double supply,
            String targetPolityId,
            String ownerPolityId,
            BiFunction<String, String, Double> attitudeLookup,
            List<String> tradingPolityIds,
            EvolutionConfig.TradeSettings tradeCfg
    ) {
        if (supply <= 0.0 || ownerPolityId == null || ownerPolityId.isEmpty()) {
            return 0.0;
        }
        double rawTotalTreatment = 0.0;
        for (String partnerId : tradingPolityIds) {
            if (partnerId.equals(ownerPolityId)) {
                continue;
            }
            rawTotalTreatment += Math.max(0.0, attitudeLookup.apply(ownerPolityId, partnerId));
        }

        double totalSharedU = Math.min(1.0, rawTotalTreatment);
        if (targetPolityId.equals(ownerPolityId)) {
            return supply * (tradeCfg.ownBaseRetentionRatio + (1.0 - totalSharedU) * tradeCfg.sharedPoolRatio);
        }
        if (totalSharedU <= 1e-9 || rawTotalTreatment <= 1e-9) {
            return 0.0;
        }
        double myTreatmentU = Math.max(0.0, attitudeLookup.apply(ownerPolityId, targetPolityId));
        if (myTreatmentU <= 0.0) {
            return 0.0;
        }
        double normalizedU = (myTreatmentU / rawTotalTreatment) * totalSharedU;
        return supply * (tradeCfg.sharedPoolRatio * (normalizedU / totalSharedU));
    }

    private static void evolveOriginLineage(
            long worldSeed,
            BiomeSampler sampler,
            SettlementPoint origin,
            List<SettlementPoint> knownAnchors,
            List<RoadSegment> knownRoads,
            int initialCursor,
            int eraCount,
            SettlementFieldParams params,
            EvolutionConfig ecoCfg,
            CultureGenConfig cultureCfg,
            FigureGenConfig figureCfg,
            List<SettlementLifecycle> outLifecycles,
            Map<String, EvolvedCulture> outCultures,
            List<EvolvedFigure> outFigures
    ) {
        // 放在 evolveOriginLineage 方法开头，替代直接 new ArrayList<>(knownAnchors)：
        List<SettlementPoint> scopedAnchors = new ArrayList<>();
        for (SettlementPoint anchor : knownAnchors) {
            if (Math.hypot(anchor.chunkX() - origin.chunkX(), anchor.chunkZ() - origin.chunkZ())
                    <= LOCAL_NEIGHBOR_RADIUS_CHUNKS) {
                scopedAnchors.add(anchor);
            }
        }
        scopedAnchors.sort(Comparator.comparing(SettlementPoint::settlementId));

        long baseSeed = SeedUtils.mix64(origin.seed() ^ 0x6A09E667F3BCC908L);
        int cursor = initialCursor;

        double anchorX = origin.chunkX();
        double anchorZ = origin.chunkZ();
        String currentCultureId = origin.cultureId();
        int finalCursor = cursor;
        outCultures.computeIfAbsent(
                currentCultureId,
                id -> createEvolvedCulture(id, null, finalCursor, origin.seed(), origin.style(), cultureCfg)
        );

        int gen = 0;
        while (cursor < eraCount) {
            long genSeed = SeedUtils.mix64(baseSeed ^ (gen * 0x9E3779B97F4A7C15L) ^ 0xBF58476D1CE4E5B9L);
            if (gen > 0) {
                double[] relocated = pickNearbyLandPoint(sampler, genSeed ^ 0x41L, anchorX, anchorZ, 10.0, 28.0);
                anchorX = relocated[0];
                anchorZ = relocated[1];
            }

            BiomeBand coreBiome = sampler.sampleChunk((int) Math.floor(anchorX), (int) Math.floor(anchorZ));
            if (gen > 0 && (coreBiome != origin.biome()
                    || ChunkFieldSampler.unit01(SeedUtils.mix64(genSeed ^ 0x77L)) < 0.45)) {
                String branchedId = origin.cultureId() + "_b" + gen;
                String parentId = currentCultureId;
                int founded = cursor;
                outCultures.computeIfAbsent(
                        branchedId,
                        id -> createEvolvedCulture(id, parentId, founded, genSeed, coreBiome.preferredStyle(), cultureCfg)
                );
                currentCultureId = branchedId;
            }

            String genSuffix = gen == 0 ? "" : "_d" + gen;
            String settlementId = origin.settlementId() + genSuffix;
            String polityId = origin.polityId();

            SettlementPoint corePoint = new SettlementPoint(
                    settlementId,
                    polityId,
                    currentCultureId,
                    origin.cellX(),
                    origin.cellZ(),
                    anchorX,
                    anchorZ,
                    coreBiome,
                    coreBiome.preferredStyle(),
                    genSeed
            );

            List<EraMilestone> coreMilestones = new ArrayList<>();
            SettlementLifecycle coreLifecycle = createLifecycleWithEconomy(
                    worldSeed, corePoint, cursor, eraCount, scopedAnchors, knownRoads, ecoCfg, coreMilestones
            );
            int collapsed = coreLifecycle.collapsedEra();
            outLifecycles.add(coreLifecycle);

            EvolvedCulture activeCulture = outCultures.get(currentCultureId);
            spawnFiguresForLifecycle(coreLifecycle, coreMilestones, activeCulture.culture(), figureCfg, outFigures);

            List<SettlementPoint> localAnchors = new ArrayList<>(scopedAnchors);
            localAnchors.add(corePoint);

            double surplusStep = ecoCfg.population.surplusPerMigrationAttempt;
            int maxOutposts = ecoCfg.population.maxOutpostsPerLineage;
            int outpostSeq = 0;
            ArrayDeque<SettlementLifecycle> frontierQueue = new ArrayDeque<>();
            frontierQueue.add(coreLifecycle);

            while (!frontierQueue.isEmpty() && outpostSeq < maxOutposts) {
                SettlementLifecycle sourceLife = frontierQueue.poll();
                SettlementPoint sourcePoint = sourceLife.point();
                int sourceFounded = sourceLife.foundedEra();
                int sourcePeak = sourceLife.peakEra();
                int sourceCollapsed = sourceLife.collapsedEra();

                for (EraSiteMetrics m : sourceLife.eraMetrics()) {
                    if (outpostSeq >= maxOutposts) {
                        break;
                    }
                    int outpostFounded = m.era();
                    if (sourceCollapsed != -1 && outpostFounded >= sourceCollapsed) {
                        break;
                    }
                    if (m.contracting() || m.perCapitaConsumption() <= 1e-6) {
                        continue;
                    }
                    double surplus = m.perCapitaAvailable() - m.perCapitaConsumption();
                    if (surplus <= 0.0) {
                        continue;
                    }

                    double surplusRatio = surplus / m.perCapitaConsumption();
                    int attemptsThisEra = 1 + (int) Math.floor(surplusRatio / surplusStep);

                    for (int a = 0; a < attemptsThisEra && outpostSeq < maxOutposts; a++) {
                        int seqIdx = outpostSeq++;
                        long outSeed = SeedUtils.mix64(
                                sourcePoint.seed()
                                        ^ ((seqIdx + 1L) * 0xD1B54A32D192ED03L)
                                        ^ (outpostFounded * 0x9E3779B97F4A7C15L)
                        );

                        List<SettlementPoint> polityHubs = new ArrayList<>();
                        for (SettlementPoint anchor : localAnchors) {
                            if (polityId.equals(anchor.polityId())) {
                                polityHubs.add(anchor);
                            }
                        }
                        SettlementPoint hub = polityHubs.isEmpty()
                                ? sourcePoint
                                : polityHubs.get(Math.floorMod(
                                Long.hashCode(SeedUtils.mix64(outSeed ^ 0x55L)),
                                polityHubs.size()
                        ));

                        double[] site = SettlementEvaluator.pickWeightedOutpostSite(
                                worldSeed,
                                sampler,
                                outSeed,
                                polityId,
                                hub.chunkX(),
                                hub.chunkZ(),
                                localAnchors,
                                params
                        );
                        if (site == null) {
                            break;
                        }
                        BiomeBand siteBiome = sampler.sampleChunk(
                                (int) Math.floor(site[0]),
                                (int) Math.floor(site[1])
                        );
                        double roadBonus = computeRoadMigrationBonus(
                                sampler, site[0], site[1], outpostFounded, knownRoads, ecoCfg.roads
                        );
                        double migrateChance = Math.clamp(
                                SettlementEvaluator.computeMigrationProbability(
                                        worldSeed,
                                        polityId,
                                        hub.chunkX(),
                                        hub.chunkZ(),
                                        hub.biome(),
                                        site[0],
                                        site[1],
                                        siteBiome,
                                        outpostFounded,
                                        sourceFounded,
                                        sourcePeak,
                                        localAnchors,
                                        params
                                ) + roadBonus,
                                0.02,
                                0.96
                        );
                        if (ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0x99L)) >= migrateChance) {
                            continue;
                        }

                        String outpostCultureId = sourcePoint.cultureId();
                        if (siteBiome != hub.biome()
                                && ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0xC3L)) < 0.35) {
                            String subId = currentCultureId + "_m" + gen + "_" + seqIdx;
                            String parentId = sourcePoint.cultureId();
                            outCultures.computeIfAbsent(
                                    subId,
                                    id -> createEvolvedCulture(
                                            id,
                                            parentId,
                                            outpostFounded,
                                            outSeed,
                                            siteBiome.preferredStyle(),
                                            cultureCfg
                                    )
                            );
                            outpostCultureId = subId;
                        }

                        SettlementPoint outpost = new SettlementPoint(
                                settlementId + "_o" + seqIdx,
                                polityId,
                                outpostCultureId,
                                origin.cellX(),
                                origin.cellZ(),
                                site[0],
                                site[1],
                                siteBiome,
                                corePoint.style(),
                                outSeed
                        );
                        localAnchors.add(outpost);
                        SettlementLifecycle childLife = createLifecycleWithEconomy(
                                worldSeed,
                                outpost,
                                outpostFounded,
                                eraCount,
                                localAnchors,
                                knownRoads,
                                ecoCfg,
                                null
                        );
                        outLifecycles.add(childLife);
                        frontierQueue.add(childLife);
                    }
                }
            }

            if (collapsed == -1) {
                break;
            }
            int hiatus = 3 + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(genSeed ^ 31L)) * 7);
            cursor = collapsed + hiatus;
            gen++;
        }
    }

    private static EvolvedCulture createEvolvedCulture(
            String cultureId,
            String parentCultureId,
            int originEra,
            long seed,
            BiomeStyle style,
            CultureGenConfig cultureCfg
    ) {
        Phonology phonology = PhonologyGenerator.createPhonology(seed, style);
        String name = PhonologyGenerator.generateWord(phonology, seed ^ 0x1111L, cultureCfg.countryNameSyllables).latin();
        int rootSpan = Math.max(1, cultureCfg.maxRootSyllables - cultureCfg.minRootSyllables + 1);
        int rootSyllables = cultureCfg.minRootSyllables
                + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(seed ^ 0x2222L)) * rootSpan);
        String root = PhonologyGenerator.generateWord(phonology, seed ^ 0x3333L, rootSyllables).latin();
        String motif = cultureCfg.architectureStyles.get(
                Math.floorMod((int) seed, cultureCfg.architectureStyles.size())
        );
        String colorHex = String.format("#%06x", Math.floorMod((int) (seed ^ (seed >>> 24)), 0x1000000));
        Culture culture = new Culture(
                name,
                root,
                parentCultureId == null ? "Origin " + style : "Branched from " + parentCultureId,
                motif,
                colorHex,
                List.copyOf(cultureCfg.defaultDeities),
                "Dialect of " + root,
                phonology
        );
        return new EvolvedCulture(cultureId, parentCultureId, originEra, culture);
    }

    private static void spawnFiguresForLifecycle(
            SettlementLifecycle lifecycle,
            List<EraMilestone> milestones,
            Culture culture,
            FigureGenConfig figureCfg,
            List<EvolvedFigure> outFigures
    ) {
        SettlementPoint sp = lifecycle.point();
        Polity carrier = new Polity(
                sp.polityId(),
                culture.name(),
                sp.biome().name(),
                sp.style().name(),
                sp.biome().name(),
                sp.seed()
        );
        for (EraMilestone ms : milestones) {
            carrier.getHistory().add(new HistoryEvent(ms.era(), ms.description(), ms.eventType(), ""));
        }
        if (carrier.getHistory().isEmpty()) {
            carrier.getHistory().add(new HistoryEvent(
                    lifecycle.foundedEra(),
                    "Founded " + sp.settlementId() + " in Era " + lifecycle.foundedEra(),
                    "POLITY_RISE",
                    ""
            ));
        }

        List<Figure> generated = FigureGenerator.generateFigures(carrier, culture, figureCfg);
        for (int i = 0; i < generated.size(); i++) {
            HistoryEvent event = carrier.getHistory().get(i % carrier.getHistory().size());
            outFigures.add(new EvolvedFigure(
                    event.getEra(),
                    sp.polityId(),
                    sp.cultureId(),
                    event.getEventType(),
                    generated.get(i)
            ));
        }
    }

    private static SettlementLifecycle createLifecycleWithEconomy(
            long worldSeed,
            SettlementPoint sitePoint,
            int foundedEra,
            int eraCount,
            List<SettlementPoint> knownAnchors,
            List<RoadSegment> knownRoads,
            EvolutionConfig ecoCfg,
            List<EraMilestone> outMilestones
    ) {
        List<ResourceDeposit> deposits = ChunkFieldSampler.buildDepositsForSite(
                worldSeed,
                sitePoint.settlementId(),
                sitePoint.seed(),
                sitePoint.biome(),
                sitePoint.chunkX(),
                sitePoint.chunkZ(),
                sitePoint.polityId(),
                ecoCfg
        );
        List<String> tradingPolities = new ArrayList<>();
        tradingPolities.add(sitePoint.polityId());
        for (SettlementPoint other : knownAnchors) {
            if (!tradingPolities.contains(other.polityId())) {
                tradingPolities.add(other.polityId());
            }
        }

        EventDrivenTimeline sim = simulateEventDrivenTimeline(
                worldSeed, sitePoint, foundedEra, eraCount, deposits, tradingPolities, knownRoads, ecoCfg
        );
        if (outMilestones != null) {
            outMilestones.addAll(sim.milestones());
        }
        return new SettlementLifecycle(
                sitePoint,
                sim.foundedEra(),
                sim.peakEra(),
                sim.collapsedEra(),
                sim.eraMetrics()
        );
    }

    private static EventDrivenTimeline simulateEventDrivenTimeline(
            long worldSeed,
            SettlementPoint self,
            int foundedEra,
            int eraCount,
            List<ResourceDeposit> deposits,
            List<String> allPolityIds,
            List<RoadSegment> knownRoads,
            EvolutionConfig ecoCfg
    ) {
        EvolutionConfig.PopulationSettings p = ecoCfg.population;
        List<EraSiteMetrics> timeline = new ArrayList<>(Math.max(0, eraCount - foundedEra));
        List<EraMilestone> milestones = new ArrayList<>();

        double[] remaining = new double[deposits.size()];
        boolean[] hiddenUnlocked = new boolean[deposits.size()];
        for (int i = 0; i < deposits.size(); i++) {
            remaining[i] = deposits.get(i).baseReserve();
        }

        double population = p.initialPopulation;
        double techLevel = p.initialTechLevel;
        int[] eraRef = {foundedEra};
        double roadBonus = ecoCfg.roads != null ? ecoCfg.roads.crossPolityAttitudeBonus : 0.0;
        BiFunction<String, String, Double> attitudeLookup = (owner, partner) -> {
            double base = deterministicTradeAttitude(worldSeed, owner, partner, ecoCfg.trade);
            if (roadBonus > 0.0 && hasCrossPolityRoad(owner, partner, eraRef[0], knownRoads)) {
                return Math.min(1.0, base + roadBonus);
            }
            return base;
        };

        int currentEra = foundedEra;
        int stepsInEra = 0;
        int distressSteps = 0;
        boolean polityRisen = false;
        boolean figureActive = true;
        int figureTenureSteps = 0;
        double figureRenown = 20.0;

        int peakEra = foundedEra;
        double bestScale = -1.0;
        int collapsedEra = -1;

        milestones.add(new EraMilestone(foundedEra, "POLITY_RISE", "Founded " + self.settlementId()));

        while (currentEra < eraCount) {
            eraRef[0] = currentEra;
            stepsInEra++;
            figureTenureSteps++;

            techLevel += p.techBaseGainPerEra + Math.log1p(population) * p.techLogPopFactor;

            boolean discoveredNew = false;
            for (int i = 0; i < deposits.size(); i++) {
                ResourceDeposit dep = deposits.get(i);
                if (!hiddenUnlocked[i] && techLevel >= dep.unlockTechLevel()) {
                    hiddenUnlocked[i] = true;
                    remaining[i] += dep.hiddenReserve();
                    discoveredNew = true;
                }
            }

            double totalAvailable = 0.0;
            for (int i = 0; i < deposits.size(); i++) {
                ResourceDeposit dep = deposits.get(i);
                double grossSupply = dep.availableSupply(remaining[i], techLevel);
                if (grossSupply <= 0.0) {
                    continue;
                }
                totalAvailable += computeSharedResourceSupply(
                        grossSupply, self.polityId(), dep.ownerPolityId(), attitudeLookup, allPolityIds, ecoCfg.trade
                );
            }

            double consumptionPerCapita = p.baseConsumptionPerCapita * (1.0 + techLevel * p.techConsumptionFactor);
            double perCapitaAvailable = population > 1e-6 ? (totalAvailable / population) : 0.0;
            double carryingCapacity = consumptionPerCapita > 1e-6 ? (totalAvailable / consumptionPerCapita) : 0.0;

            double totalDemand = population * consumptionPerCapita;
            double consumedRatio = totalAvailable > 1e-6 ? Math.min(1.0, totalDemand / totalAvailable) : 0.0;
            for (int i = 0; i < deposits.size(); i++) {
                ResourceDeposit dep = deposits.get(i);
                double grossSupply = dep.availableSupply(remaining[i], techLevel);
                remaining[i] = Math.max(
                        0.0,
                        remaining[i] - grossSupply * consumedRatio * p.depletionFactor * STEP_DEPLETION_SCALE
                );
            }

            boolean contracting = false;
            if (perCapitaAvailable >= consumptionPerCapita) {
                double surplusRatio = Math.min(1.2, (perCapitaAvailable - consumptionPerCapita) / consumptionPerCapita);
                double techGrowthCap = p.maxTechGrowthCapBase
                        + Math.min(p.maxTechGrowthCapBonus, techLevel * p.techGrowthPerLevel);
                double growthRate = Math.min(techGrowthCap, surplusRatio * (0.06 + techLevel * 0.025));
                population *= (1.0 + growthRate);
                figureRenown += 6.0 + surplusRatio * 8.0;
                distressSteps = Math.max(0, distressSteps - 2);
            } else if (discoveredNew) {
                population = Math.max(population, carryingCapacity);
                figureRenown += 18.0;
                distressSteps = 0;
            } else {
                contracting = true;
                double rawDecay = Math.min(p.maxDecayRate, p.baseDecayRate + 0.14 / (1.0 + techLevel * 0.5));
                double stepDecay = rawDecay * STEP_DECAY_SCALE;
                double floorPop = Math.max(carryingCapacity, p.collapsePopulationThreshold * 0.85);
                population = Math.max(floorPop, population * (1.0 - stepDecay));
                figureRenown -= 5.0;
                if (population < p.collapsePopulationThreshold) {
                    distressSteps++;
                } else {
                    distressSteps = Math.max(0, distressSteps - 1);
                }
            }

            double popScale = Math.sqrt(Math.max(0.0, population) / p.scaleRefPopulation);
            double techReach = 0.72 + Math.min(0.85, techLevel * 0.14);
            double scaleFactor = Math.clamp(popScale * techReach, p.minScaleFactor, p.maxScaleFactor);

            String shiftType = null;
            String shiftDesc = null;

            boolean collapsedNow = population < p.collapsePopulationThreshold
                    && distressSteps >= COLLAPSE_GRACE_STEPS;
            if (collapsedNow) {
                shiftType = "POLITY_FALL";
                shiftDesc = self.polityId() + " declined below collapse threshold";
            } else if (stepsInEra >= MIN_STEPS_BETWEEN_ERAS) {
                if (!polityRisen && (scaleFactor >= POLITY_RISE_SCALE_THRESHOLD || discoveredNew)) {
                    polityRisen = true;
                    shiftType = "POLITY_RISE";
                    shiftDesc = discoveredNew
                            ? self.polityId() + " rose after discovering new resources"
                            : self.polityId() + " rose into a major power";
                } else if (figureActive && figureRenown >= FIGURE_RISE_RENOWN) {
                    shiftType = "FIGURE_RISE";
                    shiftDesc = "A prominent figure rose in " + self.polityId();
                    figureRenown = 35.0;
                } else if (figureActive && (figureRenown <= FIGURE_FALL_RENOWN || figureTenureSteps >= FIGURE_MAX_TENURE_STEPS)) {
                    shiftType = "FIGURE_FALL";
                    shiftDesc = "A leading figure fell from prominence in " + self.polityId();
                    figureActive = false;
                } else if (!figureActive && stepsInEra >= FIGURE_SUCCESSION_COOLDOWN_STEPS) {
                    figureActive = true;
                    figureTenureSteps = 0;
                    figureRenown = 30.0;
                    shiftType = "FIGURE_RISE";
                    shiftDesc = "A new figure emerged in " + self.polityId();
                } else if (stepsInEra >= MAX_STEPS_WITHOUT_EVENT) {
                    shiftType = contracting ? "POLITY_FALL" : "POLITY_RISE";
                    shiftDesc = contracting
                            ? self.polityId() + " entered prolonged contraction"
                            : self.polityId() + " consolidated regional influence";
                }
            }

            if (shiftType != null) {
                timeline.add(new EraSiteMetrics(
                        currentEra,
                        population,
                        techLevel,
                        perCapitaAvailable,
                        consumptionPerCapita,
                        carryingCapacity,
                        contracting,
                        discoveredNew,
                        scaleFactor
                ));
                milestones.add(new EraMilestone(currentEra, shiftType, shiftDesc));
                if (scaleFactor > bestScale) {
                    bestScale = scaleFactor;
                    peakEra = currentEra;
                }
                if (collapsedEra == -1 && collapsedNow) {
                    collapsedEra = currentEra;
                }
                currentEra++;
                stepsInEra = 0;
            }
        }
        return new EventDrivenTimeline(foundedEra, peakEra, collapsedEra, timeline, milestones);
    }

    private static double deterministicTradeAttitude(
            long worldSeed,
            String ownerPolity,
            String partnerPolity,
            EvolutionConfig.TradeSettings tradeCfg
    ) {
        long h = SeedUtils.mix64(
                worldSeed
                        ^ (ownerPolity.hashCode() * 0x9E3779B97F4A7C15L)
                        ^ (partnerPolity.hashCode() * 0xBF58476D1CE4E5B9L)
        );
        if (ChunkFieldSampler.unit01(h) < tradeCfg.noTradeChance) {
            return 0.0;
        }
        return tradeCfg.minAttitudeTreatment
                + ChunkFieldSampler.unit01(SeedUtils.mix64(h ^ 0x31337L)) * tradeCfg.attitudeTreatmentSpan;
    }

    private static double[] pickNearbyLandPoint(
            BiomeSampler sampler,
            long seed,
            double originX,
            double originZ,
            double minDist,
            double maxDist
    ) {
        double fallbackX = originX;
        double fallbackZ = originZ;
        for (int attempt = 0; attempt < 12; attempt++) {
            long s = SeedUtils.mix64(seed ^ (attempt * 0x9E3779B97F4A7C15L));
            double angle = ChunkFieldSampler.unit01(s) * Math.PI * 2.0;
            double dist = minDist + ChunkFieldSampler.unit01(SeedUtils.mix64(s ^ 7L)) * (maxDist - minDist);
            double cx = originX + Math.cos(angle) * dist;
            double cz = originZ + Math.sin(angle) * dist;
            if (attempt == 0) {
                fallbackX = cx;
                fallbackZ = cz;
            }
            if (sampler.sampleChunk((int) Math.floor(cx), (int) Math.floor(cz)) != BiomeBand.OCEAN) {
                return new double[]{cx, cz};
            }
        }
        return new double[]{fallbackX, fallbackZ};
    }

    private static SettlementLifecycle findEncirclingPolity(
            SettlementLifecycle target,
            List<SettlementLifecycle> all,
            int era
    ) {
        String targetPid = target.point().polityId();
        double tx = target.point().chunkX();
        double tz = target.point().chunkZ();

        Map<String, List<SettlementLifecycle>> byOtherPolity = new HashMap<>();
        for (SettlementLifecycle other : all) {
            if (!other.isActiveAt(era)) {
                continue;
            }
            String opid = other.point().polityId();
            if (opid.equals(targetPid)) {
                continue;
            }
            if (Math.hypot(other.point().chunkX() - tx, other.point().chunkZ() - tz) <= 85.0) {
                byOtherPolity.computeIfAbsent(opid, k -> new ArrayList<>()).add(other);
            }
        }

        for (List<SettlementLifecycle> group : byOtherPolity.values()) {
            if (group.size() < 2) {
                continue;
            }
            for (int i = 0; i < group.size(); i++) {
                double ax = group.get(i).point().chunkX() - tx;
                double az = group.get(i).point().chunkZ() - tz;
                double la = Math.hypot(ax, az);
                if (la < 1e-3) {
                    continue;
                }
                for (int j = i + 1; j < group.size(); j++) {
                    double bx = group.get(j).point().chunkX() - tx;
                    double bz = group.get(j).point().chunkZ() - tz;
                    double lb = Math.hypot(bx, bz);
                    if (lb < 1e-3) {
                        continue;
                    }
                    if ((ax * bx + az * bz) / (la * lb) < -0.5) {
                        return group.get(i);
                    }
                }
            }
        }
        return null;
    }

    private static boolean hasCrossPolityRoad(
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

    private static String roadPairKey(SettlementPoint a, SettlementPoint b) {
        String ka = a.settlementId() + "@" + Math.round(a.chunkX()) + "," + Math.round(a.chunkZ());
        String kb = b.settlementId() + "@" + Math.round(b.chunkX()) + "," + Math.round(b.chunkZ());
        return ka.compareTo(kb) <= 0 ? (ka + "|" + kb) : (kb + "|" + ka);
    }

    private static List<RoadSegment> buildBaseRoadNetwork(
            BiomeSampler sampler,
            List<SettlementPoint> points,
            EvolutionConfig.RoadSettings roadCfg,
            Map<String, List<RoadPoint>> pathCache
    ) {
        if (roadCfg == null || points == null || points.size() < 2) {
            return List.of();
        }
        List<SettlementLifecycle> seeds = new ArrayList<>(points.size());
        for (SettlementPoint sp : points) {
            seeds.add(new SettlementLifecycle(sp, 0, 0, -1, List.of()));
        }
        return buildRoadNetwork(sampler, seeds, roadCfg, pathCache);
    }

    private static List<RoadSegment> buildRoadNetwork(
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            EvolutionConfig.RoadSettings roadCfg,
            Map<String, List<RoadPoint>> pathCache
    ) {
        if (roadCfg == null || lifecycles == null || lifecycles.size() < 2) {
            return List.of();
        }
        List<RoadSegment> roads = new ArrayList<>();
        Map<String, Boolean> emitted = new HashMap<>();
        int[] degree = new int[lifecycles.size()];
        double maxSpanSq = roadCfg.maxSpanChunks * roadCfg.maxSpanChunks;

        for (int i = 0; i < lifecycles.size(); i++) {
            if (degree[i] >= MAX_ROADS_PER_SITE) {
                continue;
            }
            SettlementLifecycle a = lifecycles.get(i);
            SettlementPoint pa = a.point();

            List<int[]> candidates = new ArrayList<>();
            for (int j = 0; j < lifecycles.size(); j++) {
                if (i == j || degree[j] >= MAX_ROADS_PER_SITE) {
                    continue;
                }
                SettlementPoint pb = lifecycles.get(j).point();
                double dx = pb.chunkX() - pa.chunkX();
                double dz = pb.chunkZ() - pa.chunkZ();
                double dSq = dx * dx + dz * dz;
                if (dSq < 16.0 || dSq > maxSpanSq) {
                    continue;
                }
                candidates.add(new int[]{j, (int) Math.round(dSq)});
            }
            candidates.sort(Comparator.comparingInt(c -> c[1]));

            for (int[] cand : candidates) {
                if (degree[i] >= MAX_ROADS_PER_SITE) {
                    break;
                }
                int j = cand[0];
                if (degree[j] >= MAX_ROADS_PER_SITE) {
                    continue;
                }
                SettlementLifecycle b = lifecycles.get(j);
                SettlementPoint pb = b.point();
                String pairKey = roadPairKey(pa, pb);
                if (emitted.containsKey(pairKey)) {
                    continue;
                }
                List<RoadPoint> waypoints = pathCache.computeIfAbsent(
                        pairKey,
                        k -> routeRoadAroundSpecialBiomes(
                                sampler, pa.chunkX(), pa.chunkZ(), pb.chunkX(), pb.chunkZ(), roadCfg
                        )
                );
                emitted.put(pairKey, Boolean.TRUE);
                if (waypoints.size() < 2) {
                    continue;
                }
                degree[i]++;
                degree[j]++;
                int builtEra = Math.max(a.foundedEra(), b.foundedEra());
                boolean crossPolity = !pa.polityId().equals(pb.polityId());
                String roadId = "RD_" + pa.settlementId() + "__" + pb.settlementId();
                roads.add(new RoadSegment(
                        roadId,
                        pa.settlementId(),
                        pb.settlementId(),
                        pa.polityId(),
                        pb.polityId(),
                        waypoints,
                        builtEra,
                        crossPolity
                ));
            }
        }
        return roads;
    }

    private static List<RoadPoint> routeRoadAroundSpecialBiomes(
            BiomeSampler sampler,
            double x1,
            double z1,
            double x2,
            double z2,
            EvolutionConfig.RoadSettings roadCfg
    ) {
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
                int nextIdx = (nz - minZ) * w + (nx - minX);
                if (closed[nextIdx]) {
                    continue;
                }
                double terrainCost = cachedCost[nextIdx];
                if (terrainCost < 0.0) {
                    BiomeBand biome = sampler.sampleChunk(nx * step, nz * step);
                    terrainCost = roadBiomeStepCost(biome, roadCfg);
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
        BiomeBand targetBiome = sampler.sampleChunk((int) Math.floor(targetX), (int) Math.floor(targetZ));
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
