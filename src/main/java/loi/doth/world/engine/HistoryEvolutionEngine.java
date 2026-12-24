package loi.doth.world.engine;

import loi.doth.world.engine.generation.FigureGenerator;
import loi.doth.world.engine.generation.config.CultureGenConfig;
import loi.doth.world.engine.generation.config.EconomyGenConfig;
import loi.doth.world.engine.generation.config.FigureGenConfig;
import loi.doth.world.model.data.Culture;
import loi.doth.world.model.data.Figure;
import loi.doth.world.model.data.HistoryEvent;
import loi.doth.world.model.data.Polity;
import loi.doth.world.engine.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.engine.ChunkFieldSampler.ResourceDeposit;
import loi.doth.world.engine.SettlementEvaluator.SettlementFieldParams;
import loi.doth.world.engine.SettlementEvaluator.SettlementPoint;
import loi.doth.world.engine.generation.PhonologyGenerator;
import loi.doth.world.engine.generation.PhonologyGenerator.BiomeStyle;
import loi.doth.world.engine.generation.PhonologyGenerator.Phonology;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

public final class HistoryEvolutionEngine {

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

    /** 窗口内 Polity、Culture 演化与 Figure 产生的汇总结果 */
    public record EvolutionBundle(
            List<SettlementLifecycle> lifecycles,
            Map<String, EvolvedCulture> culturesById,
            List<EvolvedFigure> figures
    ) {
    }

    private HistoryEvolutionEngine() {}

    /** 统一查询窗口内的 Polity 生命周期、Culture 演化分支以及关联 Figure */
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
        EconomyGenConfig ecoCfg = EconomyGenConfig.loadStrict();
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

        List<SettlementLifecycle> lifecycles = new ArrayList<>();
        Map<String, EvolvedCulture> culturesById = new HashMap<>();
        List<EvolvedFigure> figures = new ArrayList<>();

        for (SettlementPoint origin : points) {
            evolveOriginLineage(
                    worldSeed,
                    sampler,
                    origin,
                    points,
                    safeEras,
                    params,
                    ecoCfg,
                    cultureCfg,
                    figureCfg,
                    lifecycles,
                    culturesById,
                    figures
            );
        }
        return new EvolutionBundle(lifecycles, culturesById, figures);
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
            EconomyGenConfig.TradeSettings tradeCfg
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
            int eraCount,
            SettlementFieldParams params,
            EconomyGenConfig ecoCfg,
            CultureGenConfig cultureCfg,
            FigureGenConfig figureCfg,
            List<SettlementLifecycle> outLifecycles,
            Map<String, EvolvedCulture> outCultures,
            List<EvolvedFigure> outFigures
    ) {
        long baseSeed = SeedUtils.mix64(origin.seed() ^ 0x6A09E667F3BCC908L);
        int cursor = ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 1L)) < 0.45
                ? 0
                : 1 + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(baseSeed ^ 2L)) * 8);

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
            // 跨代重建或环境剧变时，文化发生分支演化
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
            String polityId = origin.polityId() + genSuffix;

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

            SettlementLifecycle coreLifecycle = createLifecycleWithEconomy(
                    worldSeed, corePoint, cursor, eraCount, knownAnchors, ecoCfg
            );
            int peak = coreLifecycle.peakEra();
            int collapsed = coreLifecycle.collapsedEra();
            outLifecycles.add(coreLifecycle);

            // 为本代政权的关键节点（建国、鼎盛、衰亡）产生绑定 Figure
            EvolvedCulture activeCulture = outCultures.get(currentCultureId);
            spawnFiguresForLifecycle(coreLifecycle, activeCulture.culture(), figureCfg, outFigures);

            List<SettlementPoint> localAnchors = new ArrayList<>(knownAnchors);
            localAnchors.add(corePoint);

            for (int k = 0; k < 2; k++) {
                int outpostFounded = cursor + 2 + k * 4
                        + (int) Math.floor(ChunkFieldSampler.unit01(SeedUtils.mix64(genSeed ^ (61L + k))) * 4);
                if (outpostFounded >= eraCount || (collapsed != -1 && outpostFounded >= collapsed)) {
                    continue;
                }
                long outSeed = SeedUtils.mix64(genSeed ^ ((k + 1) * 0xD1B54A32D192ED03L));
                double[] site = SettlementEvaluator.pickWeightedOutpostSite(
                        worldSeed, sampler, outSeed, polityId, anchorX, anchorZ, localAnchors, params
                );
                if (site == null) {
                    continue;
                }
                BiomeBand siteBiome = sampler.sampleChunk((int) Math.floor(site[0]), (int) Math.floor(site[1]));
                double migrateChance = SettlementEvaluator.computeMigrationProbability(
                        worldSeed,
                        polityId,
                        anchorX,
                        anchorZ,
                        coreBiome,
                        site[0],
                        site[1],
                        siteBiome,
                        outpostFounded,
                        cursor,
                        peak,
                        localAnchors,
                        params
                );
                if (ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0x99L)) >= migrateChance) {
                    continue;
                }

                // 远距离迁出且群系变化时，允许分化出子文化
                String outpostCultureId = currentCultureId;
                if (siteBiome != coreBiome
                        && ChunkFieldSampler.unit01(SeedUtils.mix64(outSeed ^ 0xC3L)) < 0.35) {
                    String subId = currentCultureId + "_m" + gen + "_" + k;
                    String parentId = currentCultureId;
                    outCultures.computeIfAbsent(
                            subId,
                            id -> createEvolvedCulture(id, parentId, outpostFounded, outSeed, siteBiome.preferredStyle(), cultureCfg)
                    );
                    outpostCultureId = subId;
                }

                SettlementPoint outpost = new SettlementPoint(
                        settlementId,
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
                outLifecycles.add(createLifecycleWithEconomy(
                        worldSeed, outpost, outpostFounded, eraCount, localAnchors, ecoCfg
                ));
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
        carrier.getHistory().add(new HistoryEvent(
                lifecycle.foundedEra(),
                "Founded " + sp.settlementId() + " in Era " + lifecycle.foundedEra(),
                "Founding",
                ""
        ));
        carrier.getHistory().add(new HistoryEvent(
                lifecycle.peakEra(),
                "Reached peak in Era " + lifecycle.peakEra(),
                "Peak",
                ""
        ));
        if (lifecycle.collapsedEra() != -1) {
            carrier.getHistory().add(new HistoryEvent(
                    lifecycle.collapsedEra(),
                    "Collapsed in Era " + lifecycle.collapsedEra(),
                    "Collapse",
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
            EconomyGenConfig ecoCfg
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

        List<EraSiteMetrics> timeline = simulateEconomyTimeline(
                worldSeed, sitePoint, foundedEra, eraCount, deposits, tradingPolities, ecoCfg
        );

        int peakEra = foundedEra;
        double bestScale = -1.0;
        int collapsedEra = -1;
        for (EraSiteMetrics m : timeline) {
            if (m.scaleFactor() > bestScale) {
                bestScale = m.scaleFactor();
                peakEra = m.era();
            }
            if (collapsedEra == -1 && m.population() < ecoCfg.population.collapsePopulationThreshold) {
                collapsedEra = m.era();
            }
        }
        return new SettlementLifecycle(sitePoint, foundedEra, peakEra, collapsedEra, timeline);
    }

    private static List<EraSiteMetrics> simulateEconomyTimeline(
            long worldSeed,
            SettlementPoint self,
            int foundedEra,
            int eraCount,
            List<ResourceDeposit> deposits,
            List<String> allPolityIds,
            EconomyGenConfig ecoCfg
    ) {
        EconomyGenConfig.PopulationSettings p = ecoCfg.population;
        List<EraSiteMetrics> timeline = new ArrayList<>(Math.max(0, eraCount - foundedEra));

        double[] remaining = new double[deposits.size()];
        boolean[] hiddenUnlocked = new boolean[deposits.size()];
        for (int i = 0; i < deposits.size(); i++) {
            remaining[i] = deposits.get(i).baseReserve();
        }

        double population = p.initialPopulation;
        double techLevel = p.initialTechLevel;
        BiFunction<String, String, Double> attitudeLookup =
                (owner, partner) -> deterministicTradeAttitude(worldSeed, owner, partner, ecoCfg.trade);

        for (int era = foundedEra; era < eraCount; era++) {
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
                remaining[i] = Math.max(0.0, remaining[i] - grossSupply * consumedRatio * p.depletionFactor);
            }

            boolean contracting = false;
            if (perCapitaAvailable >= consumptionPerCapita) {
                double surplusRatio = Math.min(1.2, (perCapitaAvailable - consumptionPerCapita) / consumptionPerCapita);
                double techGrowthCap = p.maxTechGrowthCapBase
                        + Math.min(p.maxTechGrowthCapBonus, techLevel * p.techGrowthPerLevel);
                double growthRate = Math.min(techGrowthCap, surplusRatio * (0.06 + techLevel * 0.025));
                population *= (1.0 + growthRate);
            } else if (discoveredNew) {
                population = Math.max(population, carryingCapacity);
            } else {
                contracting = true;
                double decayRate = Math.min(p.maxDecayRate, p.baseDecayRate + 0.14 / (1.0 + techLevel * 0.5));
                population = Math.max(carryingCapacity, population * (1.0 - decayRate));
            }

            double popScale = Math.sqrt(Math.max(0.0, population) / p.scaleRefPopulation);
            double techReach = 0.72 + Math.min(0.85, techLevel * 0.14);
            double scaleFactor = Math.clamp(popScale * techReach, p.minScaleFactor, p.maxScaleFactor);

            timeline.add(new EraSiteMetrics(
                    era,
                    population,
                    techLevel,
                    perCapitaAvailable,
                    consumptionPerCapita,
                    carryingCapacity,
                    contracting,
                    discoveredNew,
                    scaleFactor
            ));
        }
        return timeline;
    }

    private static double deterministicTradeAttitude(
            long worldSeed,
            String ownerPolity,
            String partnerPolity,
            EconomyGenConfig.TradeSettings tradeCfg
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
                if (la < 1e-3) continue;
                for (int j = i + 1; j < group.size(); j++) {
                    double bx = group.get(j).point().chunkX() - tx;
                    double bz = group.get(j).point().chunkZ() - tz;
                    double lb = Math.hypot(bx, bz);
                    if (lb < 1e-3) continue;
                    if ((ax * bx + az * bz) / (la * lb) < -0.5) {
                        return group.get(i);
                    }
                }
            }
        }
        return null;
    }
}
