package loi.doth.world.engine.generation.config;

import loi.doth.world.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class EvolutionConfig {
    public static final String FILE_NAME = "evolution.cfg.json";
    public static final ConfigSpec<EvolutionConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, EvolutionConfig.class, EvolutionConfig::validate);

    public Integer schemaVersion;
    public LineageSettings lineage;
    public TerritorySettings territory;
    public PopulationSettings population;
    public DepositSettings deposits;
    public TradeSettings trade;
    public RoadSettings roads;

    public static class LineageSettings {
        public Integer driftPadChunks;
        public Double eraZeroFoundChance;
        public Integer minDelayedStartEra;
        public Integer delayedStartSpan;
        public Double rebuildMinDist;
        public Double rebuildMaxDist;
        public Integer rebuildAttempts;
        public Integer minHiatusEras;
        public Integer hiatusSpanEras;
        public Integer maxOutpostWindows;
        public Integer outpostFirstOffset;
        public Integer outpostWindowStride;
        public Integer outpostWindowJitter;
        public Double rebuildCultureBranchChance;
        public Double migrationCultureBranchChance;
    }

    public static class TerritorySettings {
        public Double minGrowthScale;
        public Double secondaryOutpostSynergy;
        public Double encirclementRadius;
        public Double encirclementCosThreshold;
    }

    public static class PopulationSettings {
        public Double initialPopulation;
        public Double collapsePopulationThreshold;
        public Double initialTechLevel;
        public Double techBaseGainPerEra;
        public Double techLogPopFactor;
        public Double baseConsumptionPerCapita;
        public Double techConsumptionFactor;
        public Double maxSurplusRatio;
        public Double maxTechGrowthCapBase;
        public Double maxTechGrowthCapBonus;
        public Double techGrowthPerLevel;
        public Double growthSurplusBase;
        public Double growthSurplusTechSlope;
        public Double maxDecayRate;
        public Double baseDecayRate;
        public Double decayTechNumerator;
        public Double decayTechSlope;
        public Double depletionFactor;
        public Double scaleRefPopulation;
        public Double surplusPerMigrationAttempt;
        public Integer maxOutpostsPerLineage;
        public Double techReachBase;
        public Double techReachMaxBonus;
        public Double techReachPerLevel;
        public Double minScaleFactor;
        public Double maxScaleFactor;
    }

    public static class DepositSettings {
        public Integer minDepositsPerSite;
        public Integer maxDepositsPerSite;
        public Double scatterRadiusChunks;
        public Double baseReserveMin;
        public Double baseReserveRichnessScale;
        public Double baseReserveJitter;
        public Double hiddenReserveMin;
        public Double hiddenReserveRichnessScale;
        public Double unlockTechBase;
        public Double unlockTechPerIndex;
        public Double unlockTechJitter;
        public Double maxYieldBase;
        public Double maxYieldRichnessScale;
        public Double techYieldMultiplier;
    }

    public static class TradeSettings {
        public Double ownBaseRetentionRatio;
        public Double sharedPoolRatio;
        public Double noTradeChance;
        public Double minAttitudeTreatment;
        public Double attitudeTreatmentSpan;
    }
    public static class RoadSettings {
        public Integer gridStepChunks;
        public Integer searchPadCells;
        public Double maxSpanChunks;
        public Double corridorChunks;
        public Double maxMigrationBonus;
        public Double crossPolityAttitudeBonus;
        public Double defaultStepCost;
        public Double endpointFallbackCost;
        public List<String> blockedBiomes;
        public List<String> noMigrationBonusBiomes;
        public Map<String, Double> biomeStepCosts;
    }

    public static EvolutionConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    private static void validate(EvolutionConfig cfg, Path path, String url) {
        HistoryConfigManager.require(cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url);

        LineageSettings l = cfg.lineage;
        HistoryConfigManager.require(l != null
                        && l.driftPadChunks != null && l.driftPadChunks >= 0
                        && isUnit(l.eraZeroFoundChance)
                        && l.minDelayedStartEra != null && l.delayedStartSpan != null && l.delayedStartSpan >= 1
                        && isNonNegative(l.rebuildMinDist) && isPositive(l.rebuildMaxDist)
                        && l.rebuildMaxDist >= l.rebuildMinDist
                        && l.rebuildAttempts != null && l.rebuildAttempts >= 1
                        && l.minHiatusEras != null && l.minHiatusEras >= 0
                        && l.hiatusSpanEras != null && l.hiatusSpanEras >= 1
                        && l.maxOutpostWindows != null && l.maxOutpostWindows >= 0
                        && isUnit(l.rebuildCultureBranchChance) && isUnit(l.migrationCultureBranchChance),
                FILE_NAME, path, "Invalid lineage parameters.", url);

        TerritorySettings te = cfg.territory;
        HistoryConfigManager.require(te != null
                        && isPositive(te.minGrowthScale)
                        && isUnit(te.secondaryOutpostSynergy)
                        && isPositive(te.encirclementRadius)
                        && te.encirclementCosThreshold != null
                        && te.encirclementCosThreshold >= -1.0
                        && te.encirclementCosThreshold <= 1.0,
                FILE_NAME, path, "Invalid territory parameters.", url);

        PopulationSettings p = cfg.population;
        HistoryConfigManager.require(p != null
                        && isPositive(p.initialPopulation)
                        && isNonNegative(p.collapsePopulationThreshold)
                        && p.collapsePopulationThreshold < p.initialPopulation
                        && isPositive(p.baseConsumptionPerCapita)
                        && isUnit(p.depletionFactor)
                        && isPositive(p.scaleRefPopulation)
                        && isPositive(p.minScaleFactor) && isPositive(p.maxScaleFactor)
                        && p.minScaleFactor <= p.maxScaleFactor,
                FILE_NAME, path, "Invalid population parameters.", url);

        DepositSettings d = cfg.deposits;
        HistoryConfigManager.require(d != null
                        && d.minDepositsPerSite != null && d.maxDepositsPerSite != null
                        && d.minDepositsPerSite >= 1 && d.maxDepositsPerSite >= d.minDepositsPerSite
                        && isPositive(d.scatterRadiusChunks) && isPositive(d.maxYieldBase),
                FILE_NAME, path, "Invalid deposits parameters.", url);

        TradeSettings tr = cfg.trade;
        HistoryConfigManager.require(tr != null
                        && isUnit(tr.ownBaseRetentionRatio) && isUnit(tr.sharedPoolRatio)
                        && Math.abs((tr.ownBaseRetentionRatio + tr.sharedPoolRatio) - 1.0) <= 1e-6
                        && isUnit(tr.noTradeChance),
                FILE_NAME, path, "Require ownBaseRetentionRatio + sharedPoolRatio == 1.0.", url);

        RoadSettings r = cfg.roads;
        HistoryConfigManager.require(r != null,
                FILE_NAME, path, "roads section is required.", url);
        HistoryConfigManager.require(r.gridStepChunks != null && r.gridStepChunks >= 1
                        && r.searchPadCells != null && r.searchPadCells >= 1
                        && r.maxSpanChunks != null && Double.isFinite(r.maxSpanChunks) && r.maxSpanChunks > 0.0
                        && r.corridorChunks != null && Double.isFinite(r.corridorChunks) && r.corridorChunks > 0.0
                        && r.maxMigrationBonus != null && Double.isFinite(r.maxMigrationBonus)
                        && r.maxMigrationBonus >= 0.0 && r.maxMigrationBonus <= 1.0
                        && r.crossPolityAttitudeBonus != null && Double.isFinite(r.crossPolityAttitudeBonus)
                        && r.crossPolityAttitudeBonus >= 0.0 && r.crossPolityAttitudeBonus <= 1.0
                        && r.defaultStepCost != null && Double.isFinite(r.defaultStepCost) && r.defaultStepCost > 0.0
                        && r.endpointFallbackCost != null && Double.isFinite(r.endpointFallbackCost) && r.endpointFallbackCost > 0.0
                        && r.blockedBiomes != null
                        && r.noMigrationBonusBiomes != null
                        && r.biomeStepCosts != null,
                FILE_NAME, path, "Invalid roads parameters.", url);
        for (Map.Entry<String, Double> entry : r.biomeStepCosts.entrySet()) {
            String key = entry.getKey();
            Double cost = entry.getValue();
            HistoryConfigManager.require(key != null && !key.isBlank()
                            && cost != null && Double.isFinite(cost) && cost > 0.0,
                    FILE_NAME, path, "Invalid roads.biomeStepCosts entry.", url);
        }
        HistoryConfigManager.require(
                p.surplusPerMigrationAttempt != null
                        && Double.isFinite(p.surplusPerMigrationAttempt)
                        && p.surplusPerMigrationAttempt > 0.0,
                FILE_NAME, path, "population.surplusPerMigrationAttempt must be > 0.", url
        );
        HistoryConfigManager.require(
                p.maxOutpostsPerLineage != null && p.maxOutpostsPerLineage >= 1,
                FILE_NAME, path, "population.maxOutpostsPerLineage must be >= 1.", url
        );
    }

    private static boolean isUnit(Double v) {
        return v != null && Double.isFinite(v) && v >= 0.0 && v <= 1.0;
    }

    private static boolean isPositive(Double v) {
        return v != null && Double.isFinite(v) && v > 0.0;
    }

    private static boolean isNonNegative(Double v) {
        return v != null && Double.isFinite(v) && v >= 0.0;
    }
}
