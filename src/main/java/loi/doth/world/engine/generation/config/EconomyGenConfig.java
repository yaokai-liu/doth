package loi.doth.world.engine.generation.config;

import loi.doth.world.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;

public class EconomyGenConfig {
    public static final String FILE_NAME = "economy.gen.cfg.json";
    public static final ConfigSpec<EconomyGenConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, EconomyGenConfig.class, EconomyGenConfig::validate);

    public Integer schemaVersion;
    public PopulationSettings population;
    public DepositSettings deposits;
    public TradeSettings trade;

    public static class PopulationSettings {
        public Double initialPopulation;
        public Double collapsePopulationThreshold;
        public Double initialTechLevel;
        public Double techBaseGainPerEra;
        public Double techLogPopFactor;
        public Double baseConsumptionPerCapita;
        public Double techConsumptionFactor;
        public Double maxTechGrowthCapBase;
        public Double maxTechGrowthCapBonus;
        public Double techGrowthPerLevel;
        public Double maxDecayRate;
        public Double baseDecayRate;
        public Double depletionFactor;
        public Double scaleRefPopulation;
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

    public static EconomyGenConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    private static void validate(EconomyGenConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );

        PopulationSettings p = cfg.population;
        HistoryConfigManager.require(p != null, FILE_NAME, path, "population section is required.", downloadUrl);
        HistoryConfigManager.require(
                isPositive(p.initialPopulation)
                        && isNonNegative(p.collapsePopulationThreshold)
                        && p.collapsePopulationThreshold < p.initialPopulation,
                FILE_NAME, path, "Require 0 <= collapsePopulationThreshold < initialPopulation.", downloadUrl
        );
        HistoryConfigManager.require(
                isNonNegative(p.initialTechLevel)
                        && isNonNegative(p.techBaseGainPerEra)
                        && isNonNegative(p.techLogPopFactor)
                        && isPositive(p.baseConsumptionPerCapita)
                        && isNonNegative(p.techConsumptionFactor),
                FILE_NAME, path, "Invalid tech or consumption parameters.", downloadUrl
        );
        HistoryConfigManager.require(
                isUnit(p.maxDecayRate)
                        && isUnit(p.baseDecayRate)
                        && p.baseDecayRate <= p.maxDecayRate
                        && isUnit(p.depletionFactor),
                FILE_NAME, path, "Invalid decay or depletion rates.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(p.scaleRefPopulation)
                        && isPositive(p.minScaleFactor)
                        && isPositive(p.maxScaleFactor)
                        && p.minScaleFactor <= p.maxScaleFactor,
                FILE_NAME, path, "Invalid scale factor bounds.", downloadUrl
        );

        DepositSettings d = cfg.deposits;
        HistoryConfigManager.require(d != null, FILE_NAME, path, "deposits section is required.", downloadUrl);
        HistoryConfigManager.require(
                d.minDepositsPerSite != null && d.maxDepositsPerSite != null
                        && d.minDepositsPerSite >= 1 && d.maxDepositsPerSite >= d.minDepositsPerSite,
                FILE_NAME, path, "Require 1 <= minDepositsPerSite <= maxDepositsPerSite.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(d.scatterRadiusChunks)
                        && isNonNegative(d.baseReserveMin)
                        && isNonNegative(d.baseReserveRichnessScale)
                        && isNonNegative(d.baseReserveJitter)
                        && isNonNegative(d.hiddenReserveMin)
                        && isNonNegative(d.hiddenReserveRichnessScale)
                        && isNonNegative(d.unlockTechBase)
                        && isNonNegative(d.unlockTechPerIndex)
                        && isNonNegative(d.unlockTechJitter)
                        && isPositive(d.maxYieldBase)
                        && isNonNegative(d.maxYieldRichnessScale)
                        && isNonNegative(d.techYieldMultiplier),
                FILE_NAME, path, "Invalid deposit reserve/yield parameters.", downloadUrl
        );

        TradeSettings t = cfg.trade;
        HistoryConfigManager.require(t != null, FILE_NAME, path, "trade section is required.", downloadUrl);
        HistoryConfigManager.require(
                isUnit(t.ownBaseRetentionRatio)
                        && isUnit(t.sharedPoolRatio)
                        && Math.abs((t.ownBaseRetentionRatio + t.sharedPoolRatio) - 1.0) <= 1e-6,
                FILE_NAME, path, "Require ownBaseRetentionRatio + sharedPoolRatio == 1.0.", downloadUrl
        );
        HistoryConfigManager.require(
                isUnit(t.noTradeChance)
                        && isNonNegative(t.minAttitudeTreatment)
                        && isNonNegative(t.attitudeTreatmentSpan),
                FILE_NAME, path, "Invalid trade attitude parameters.", downloadUrl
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
