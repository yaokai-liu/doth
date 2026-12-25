package loi.doth.world.engine.generation;

import loi.doth.config.CultureGenConfig;
import loi.doth.config.EvolutionConfig;
import loi.doth.config.FigureGenConfig;
import loi.doth.world.data.Culture;
import loi.doth.world.data.Evolution.*;
import loi.doth.world.data.Figure;
import loi.doth.world.data.HistoryEvent;
import loi.doth.world.data.Phonology.*;
import loi.doth.world.data.Polity;
import loi.doth.world.data.Road.RoadSegment;
import loi.doth.world.data.Settlement.*;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.engine.generation.ChunkFieldSampler.ResourceDeposit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.ToLongFunction;

public final class SettlementEvolutionEngine {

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
    private static final int MAX_TRADE_PARTNERS = 6;
    private static final double LOCAL_NEIGHBOR_RADIUS_CHUNKS = 256.0;
    private static final int POLITY_MERGE_DELAY_ERAS = 6;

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

    private SettlementEvolutionEngine() {
    }

    /** 并行演化全部初始谱系（兼容旧签名：使用默认 ResourceCatalog） */
    public static SettlementEvolutionResult evolveAllLineages(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> initialPoints,
            Map<String, EvolvedCulture> seedCultures,
            List<RoadSegment> baseRoads,
            int eraCount,
            boolean staggerInitialEra,
            SettlementFieldParams params,
            EvolutionConfig ecoCfg,
            CultureGenConfig cultureCfg,
            FigureGenConfig figureCfg
    ) {
        return evolveAllLineages(
                worldSeed,
                sampler,
                initialPoints,
                seedCultures,
                baseRoads,
                eraCount,
                staggerInitialEra,
                params,
                ecoCfg,
                cultureCfg,
                figureCfg,
                ResourceCatalog.defaults()
        );
    }

    /** 并行演化全部初始谱系，并按原顺序合并结果（保证跨瓦片确定性） */
    public static SettlementEvolutionResult evolveAllLineages(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementPoint> initialPoints,
            Map<String, EvolvedCulture> seedCultures,
            List<RoadSegment> baseRoads,
            int eraCount,
            boolean staggerInitialEra,
            SettlementFieldParams params,
            EvolutionConfig ecoCfg,
            CultureGenConfig cultureCfg,
            FigureGenConfig figureCfg,
            ResourceCatalog resourceCatalog
    ) {
        ResourceCatalog catalog = resourceCatalog != null ? resourceCatalog : ResourceCatalog.defaults();
        List<SettlementPoint> filteredOrigins = new ArrayList<>(initialPoints.size());
        for (SettlementPoint sp : initialPoints) {
            int cx = (int) Math.floor(sp.chunkX());
            int cz = (int) Math.floor(sp.chunkZ());
            if (ChunkFieldSampler.allowMaritimeSite(
                    sampler, sp.seed(), cx, cz, 0, filteredOrigins, params.minSpacingChunks()
            )) {
                filteredOrigins.add(sp);
            }
        }

        List<LineageResult> perOrigin = filteredOrigins.parallelStream()
                .map(origin -> {
                    int initialEra = 0;
                    if (staggerInitialEra) {
                        long baseSeed = SeedUtils.mix64(origin.seed() ^ 0x6A09E667F3BCC908L);
                        initialEra = ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 1L)) < 0.45
                                ? 0
                                : 1 + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 2L)) * 8);
                    }
                    List<SettlementLifecycle> localLifecycles = new ArrayList<>();
                    Map<String, EvolvedCulture> localCultures = new LinkedHashMap<>();
                    List<EvolvedFigure> localFigures = new ArrayList<>();
                    evolveOriginLineage(
                            worldSeed,
                            sampler,
                            origin,
                            filteredOrigins,
                            baseRoads,
                            initialEra,
                            eraCount,
                            params,
                            ecoCfg,
                            cultureCfg,
                            figureCfg,
                            catalog,
                            localLifecycles,
                            localCultures,
                            localFigures
                    );
                    return new LineageResult(localLifecycles, localCultures, localFigures);
                })
                .toList();

        List<SettlementLifecycle> lifecycles = new ArrayList<>();
        Map<String, EvolvedCulture> culturesById = new LinkedHashMap<>();
        if (seedCultures != null) {
            culturesById.putAll(seedCultures);
        }
        List<EvolvedFigure> figures = new ArrayList<>();
        for (LineageResult part : perOrigin) {
            lifecycles.addAll(part.lifecycles());
            part.cultures().forEach(culturesById::putIfAbsent);
            figures.addAll(part.figures());
        }
        return new SettlementEvolutionResult(lifecycles, culturesById, figures);
    }

    /** 计算任意区块在指定纪元下的存活政权、文化归属（含同文化跨纪元融合桥接）与高度 */
    public static ChunkEraState sampleEraStateAtChunk(
            long geoSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> nearbyLifecycles,
            int chunkX,
            int chunkZ,
            int era,
            SettlementFieldParams params
    ) {
        BiomeBand biome = sampler.sampleChunkAtEra(chunkX, chunkZ, era);
        int elevationMilli = sampler.sampleElevationMilliAtEra(chunkX, chunkZ, era);
        double wx = chunkX + 0.5 + ChunkFieldSampler.warpCoord(geoSeed, chunkX, chunkZ, true);
        double wz = chunkZ + 0.5 + ChunkFieldSampler.warpCoord(geoSeed, chunkX, chunkZ, false);
        double maxDist = params.influenceScaleChunks() * 8.0;
        double maxDistSq = maxDist * maxDist;

        SettlementLifecycle bestActive = null;
        double bestActiveInfluence = 0.0;
        SettlementLifecycle bestCultural = null;
        double bestCulturalInfluence = 0.0;

        Map<String, Double> combinedPolityInfluence = new HashMap<>();
        Map<String, SettlementLifecycle> repByPolity = new HashMap<>();
        Map<String, List<SettlementLifecycle>> activeByCulture = new HashMap<>();
        Map<String, SettlementLifecycle> strongestByCulture = new HashMap<>();
        Map<String, Double> strongestScoreByCulture = new HashMap<>();

        double bridgeRadius = Math.min(360.0, 70.0 + era * 8.5);
        double cullDist = Math.max(maxDist, bridgeRadius);
        double cullDistSq = cullDist * cullDist;
        for (SettlementLifecycle life : nearbyLifecycles) {
            double expansion = life.expansionFactorAt(era);
            if (expansion <= 0.0) {
                continue;
            }
            SettlementPoint sp = life.point();
            double dx = wx - sp.chunkX();
            double dz = wz - sp.chunkZ();
            double distSq = dx * dx + dz * dz;
            if (distSq > cullDistSq) {
                continue;
            }
            if (life.isActiveAt(era)) {
                activeByCulture.computeIfAbsent(sp.cultureId(), k -> new ArrayList<>()).add(life);
                double prevTop = strongestScoreByCulture.getOrDefault(sp.cultureId(), -1.0);
                if (expansion > prevTop) {
                    strongestScoreByCulture.put(sp.cultureId(), expansion);
                    strongestByCulture.put(sp.cultureId(), life);
                }
            }
            double dist = Math.sqrt(distSq);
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

        // 同文化多个聚落随纪元推移逐步桥接连片
        for (Map.Entry<String, List<SettlementLifecycle>> entry : activeByCulture.entrySet()) {
            double bridge = sampleSameCultureBridgeStrength(entry.getValue(), chunkX, chunkZ, era);
            if (bridge > bestCulturalInfluence) {
                bestCulturalInfluence = bridge;
                bestCultural = strongestByCulture.get(entry.getKey());
            }
        }

        SettlementLifecycle polity = (bestActive != null && bestActiveInfluence >= params.minClaimThreshold())
                ? bestActive
                : null;
        if (polity != null && bestActiveInfluence < 0.42) {
            SettlementLifecycle annexer = findEncirclingPolity(polity, nearbyLifecycles, era);
            if (annexer != null) {
                polity = annexer;
            }
        }

        SettlementLifecycle culture = (bestCultural != null && bestCulturalInfluence >= params.minClaimThreshold())
                ? bestCultural
                : null;
        return new ChunkEraState(biome, polity, culture, elevationMilli);
    }

    private static double sampleSameCultureBridgeStrength(
            List<SettlementLifecycle> sameCultureSites,
            int chunkX,
            int chunkZ,
            int era
    ) {
        if (sameCultureSites.size() < 2) {
            return 0.0;
        }
        double maxBridgeDist = Math.min(360.0, 70.0 + era * 8.5);
        double maxBridgeDistSq = maxBridgeDist * maxBridgeDist;
        double halfWidth = Math.min(64.0, 10.0 + era * 1.4);
        double best = 0.0;

        for (int i = 0; i < sameCultureSites.size(); i++) {
            SettlementLifecycle la = sameCultureSites.get(i);
            double ax = la.point().chunkX();
            double az = la.point().chunkZ();
            for (int j = i + 1; j < sameCultureSites.size(); j++) {
                SettlementLifecycle lb = sameCultureSites.get(j);
                double bx = lb.point().chunkX();
                double bz = lb.point().chunkZ();
                double abx = bx - ax;
                double abz = bz - az;
                double lenSq = abx * abx + abz * abz;
                if (lenSq <= 1e-6 || lenSq > maxBridgeDistSq) {
                    continue;
                }
                double t = Math.clamp(((chunkX - ax) * abx + (chunkZ - az) * abz) / lenSq, 0.0, 1.0);
                double px = ax + abx * t;
                double pz = az + abz * t;
                double perpDist = Math.hypot(chunkX - px, chunkZ - pz);
                if (perpDist >= halfWidth) {
                    continue;
                }
                double falloff = 1.0 - perpDist / halfWidth;
                double spanFactor = 1.0 - Math.sqrt(lenSq) / (maxBridgeDist * 1.15);
                best = Math.max(best, falloff * Math.clamp(spanFactor, 0.25, 1.0));
            }
        }
        return best;
    }

    /** 同势力 / 跨势力资源共享分配（兼容旧签名：默认所有伙伴对该品类有需求） */
    public static double computeSharedResourceSupply(
            double supply,
            String targetPolityId,
            String ownerPolityId,
            BiFunction<String, String, Double> attitudeLookup,
            List<String> tradingPolityIds,
            EvolutionConfig.TradeSettings tradeCfg
    ) {
        ResourceCatalog defaults = ResourceCatalog.defaults();
        return computeSharedResourceSupply(
                supply,
                defaults.fallbackId(),
                defaults,
                targetPolityId,
                ownerPolityId,
                attitudeLookup,
                tradingPolityIds,
                polityId -> 0L,
                tradeCfg
        );
    }

    /** 按可配置 ResourceCatalog 与 long 位掩码拆分共享：仅向本地缺失该品类的贸易伙伴分配共享池 */
    public static double computeSharedResourceSupply(
            double supply,
            String resourceKind,
            ResourceCatalog catalog,
            String targetPolityId,
            String ownerPolityId,
            BiFunction<String, String, Double> attitudeLookup,
            List<String> tradingPolityIds,
            ToLongFunction<String> resourceMaskLookup,
            EvolutionConfig.TradeSettings tradeCfg
    ) {
        if (supply <= 0.0 || ownerPolityId == null || ownerPolityId.isEmpty()) {
            return 0.0;
        }
        long kindBit = catalog.bitOf(resourceKind);
        double rawTotalTreatment = 0.0;
        for (String partnerId : tradingPolityIds) {
            if (partnerId.equals(ownerPolityId)) {
                continue;
            }
            if (kindBit != 0L && (resourceMaskLookup.applyAsLong(partnerId) & kindBit) != 0L) {
                continue;
            }
            rawTotalTreatment += Math.max(0.0, attitudeLookup.apply(ownerPolityId, partnerId));
        }

        double totalSharedU = Math.min(1.0, rawTotalTreatment);
        if (targetPolityId.equals(ownerPolityId)) {
            return supply * (tradeCfg.ownBaseRetentionRatio + (1.0 - totalSharedU) * tradeCfg.sharedPoolRatio);
        }
        if (kindBit != 0L && (resourceMaskLookup.applyAsLong(targetPolityId) & kindBit) != 0L) {
            return 0.0;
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

    static double deterministicTradeAttitude(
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
            ResourceCatalog catalog,
            List<SettlementLifecycle> outLifecycles,
            Map<String, EvolvedCulture> outCultures,
            List<EvolvedFigure> outFigures
    ) {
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

            BiomeBand coreBiome = sampler.sampleChunkAtEra((int) Math.floor(anchorX), (int) Math.floor(anchorZ), cursor);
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
                    worldSeed,
                    sampler,
                    corePoint,
                    cursor,
                    eraCount,
                    scopedAnchors,
                    knownRoads,
                    ecoCfg,
                    catalog,
                    coreMilestones
            );
            int collapsed = coreLifecycle.collapsedEra();
            outLifecycles.add(coreLifecycle);

            EvolvedCulture activeCulture = outCultures.get(currentCultureId);
            spawnFiguresForLifecycle(coreLifecycle, coreMilestones, activeCulture.culture(), figureCfg, outFigures);

            List<SettlementPoint> localAnchors = new ArrayList<>(scopedAnchors);
            localAnchors.add(corePoint);
            List<SettlementPoint> polityHubs = new ArrayList<>();
            polityHubs.add(corePoint);

            double surplusStep = ecoCfg.population.surplusPerMigrationAttempt;
            int maxOutposts = ecoCfg.population.maxOutpostsPerLineage;
            int createdCount = 0;
            int attemptSeq = 0;

            for (EraSiteMetrics m : coreLifecycle.eraMetrics()) {
                if (createdCount >= maxOutposts) {
                    break;
                }
                int outpostFounded = m.era();
                if (collapsed != -1 && outpostFounded >= collapsed) {
                    break;
                }
                if (m.contracting() || m.perCapitaConsumption() <= 1e-6) {
                    continue;
                }
                double surplus = m.perCapitaAvailable() - m.perCapitaConsumption();
                if (surplus <= 0.0) {
                    continue;
                }

                int remainingQuota = maxOutposts - createdCount;
                int attemptsThisEra = Math.min(
                        remainingQuota,
                        1 + (int) Math.floor((surplus / m.perCapitaConsumption()) / surplusStep)
                );

                for (int a = 0; a < attemptsThisEra && createdCount < maxOutposts; a++) {
                    int seqIdx = attemptSeq++;
                    long outSeed = SeedUtils.mix64(
                            corePoint.seed()
                                    ^ ((seqIdx + 1L) * 0xD1B54A32D192ED03L)
                                    ^ (outpostFounded * 0x9E3779B97F4A7C15L)
                    );

                    SettlementPoint hub = polityHubs.get(Math.floorMod(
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
                    int siteCx = (int) Math.floor(site[0]);
                    int siteCz = (int) Math.floor(site[1]);
                    if (!ChunkFieldSampler.allowMaritimeSite(
                            sampler, outSeed, siteCx, siteCz, outpostFounded, localAnchors, params.minSpacingChunks()
                    )) {
                        continue;
                    }

                    BiomeBand siteBiome = sampler.sampleChunkAtEra(siteCx, siteCz, outpostFounded);
                    double roadBonus = RoadEvolutionEngine.computeRoadMigrationBonus(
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
                                    cursor,
                                    coreLifecycle.peakEra(),
                                    localAnchors,
                                    params
                            ) + roadBonus,
                            0.02,
                            0.96
                    );
                    if (ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0x99L)) >= migrateChance) {
                        continue;
                    }

                    int outpostIdNum = createdCount++;
                    String outpostCultureId = hub.cultureId();
                    if (siteBiome != hub.biome()
                            && ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0xC3L)) < 0.35) {
                        String subId = currentCultureId + "_m" + gen + "_" + outpostIdNum;
                        String parentId = hub.cultureId();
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
                            settlementId + "_o" + outpostIdNum,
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
                    polityHubs.add(outpost);
                    outLifecycles.add(createLifecycleWithEconomy(
                            worldSeed,
                            sampler,
                            outpost,
                            outpostFounded,
                            eraCount,
                            localAnchors,
                            knownRoads,
                            ecoCfg,
                            catalog,
                            null
                    ));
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
        CulturePhonology phonology = PhonologyGenerator.createPhonology(seed, style);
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
            BiomeSampler sampler,
            SettlementPoint sitePoint,
            int foundedEra,
            int eraCount,
            List<SettlementPoint> knownAnchors,
            List<RoadSegment> knownRoads,
            EvolutionConfig ecoCfg,
            ResourceCatalog catalog,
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
                ecoCfg,
                catalog
        );

        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        Map<String, Long> polityResourceMasks = new HashMap<>();
        long selfMask = ChunkFieldSampler.sampleLocalResourceMask(
                geoSeed,
                sampler,
                (int) Math.floor(sitePoint.chunkX()),
                (int) Math.floor(sitePoint.chunkZ()),
                foundedEra,
                catalog
        );
        polityResourceMasks.put(sitePoint.polityId(), selfMask);

        List<String> tradingPolities = new ArrayList<>(MAX_TRADE_PARTNERS + 1);
        tradingPolities.add(sitePoint.polityId());
        for (SettlementPoint other : knownAnchors) {
            long otherMask = ChunkFieldSampler.sampleLocalResourceMask(
                    geoSeed,
                    sampler,
                    (int) Math.floor(other.chunkX()),
                    (int) Math.floor(other.chunkZ()),
                    foundedEra,
                    catalog
            );
            polityResourceMasks.merge(other.polityId(), otherMask, (a, b) -> a | b);
            if (tradingPolities.size() <= MAX_TRADE_PARTNERS
                    && !tradingPolities.contains(other.polityId())) {
                tradingPolities.add(other.polityId());
            }
        }

        EventDrivenTimeline sim = simulateEventDrivenTimeline(
                worldSeed,
                sitePoint,
                foundedEra,
                eraCount,
                deposits,
                tradingPolities,
                polityResourceMasks,
                catalog,
                knownRoads,
                ecoCfg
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
            Map<String, Long> polityResourceMasks,
            ResourceCatalog catalog,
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
            if (roadBonus > 0.0 && RoadEvolutionEngine.hasCrossPolityRoad(owner, partner, eraRef[0], knownRoads)) {
                return Math.min(1.0, base + roadBonus);
            }
            return base;
        };
        ToLongFunction<String> resourceMaskLookup =
                pid -> polityResourceMasks != null ? polityResourceMasks.getOrDefault(pid, 0L) : 0L;

        double initConsumption = p.baseConsumptionPerCapita * (1.0 + techLevel * p.techConsumptionFactor);
        double initPopScale = Math.sqrt(Math.max(0.0, population) / p.scaleRefPopulation);
        double initTechReach = 0.72 + Math.min(0.85, techLevel * 0.14);
        double initScale = Math.clamp(initPopScale * initTechReach, p.minScaleFactor, p.maxScaleFactor);

        timeline.add(new EraSiteMetrics(
                foundedEra,
                population,
                techLevel,
                0.0,
                initConsumption,
                population,
                false,
                false,
                initScale
        ));
        milestones.add(new EraMilestone(foundedEra, "POLITY_RISE", "Founded " + self.settlementId()));

        int currentEra = foundedEra + 1;
        int stepsInEra = 0;
        int distressSteps = 0;
        boolean polityRisen = false;
        boolean figureActive = true;
        int figureTenureSteps = 0;
        double figureRenown = 20.0;

        int peakEra = foundedEra;
        double bestScale = initScale;
        int collapsedEra = -1;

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
                        grossSupply,
                        dep.resourceKind(),
                        catalog,
                        self.polityId(),
                        dep.ownerPolityId(),
                        attitudeLookup,
                        allPolityIds,
                        resourceMaskLookup,
                        ecoCfg.trade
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
}
