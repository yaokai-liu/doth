package loi.doth.world.engine.generation.config;

import loi.doth.world.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.Map;

public class WorldSpaceConfig {
    public static final String FILE_NAME = "worldspace.cfg.json";
    public static final ConfigSpec<WorldSpaceConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, WorldSpaceConfig.class, WorldSpaceConfig::validate);

    public Integer schemaVersion;
    public Double worldExtent;
    public SettlementSettings settlements;
    public ConnectivitySettings connectivity;
    public InteractionSettings interaction;
    public RuinSettings ruins;
    public BorderSettings borders;

    public static class SettlementSettings {
        public Integer minInitialSettlements;
        public Integer maxInitialSettlements;
        public Double minSpacing;
        public Double minSuitability;
        public Double defaultSuitability;
        public Map<String, Double> biomeSuitability;
        public Map<String, Double> resourceSuitabilityBonus;
        public Map<String, Double> featureSuitabilityBonus;
    }

    public static class ConnectivitySettings {
        public Integer maxNeighborsPerRegion;
        public Double maxEdgeDistance;
        public Double defaultTravelCost;
        public Map<String, Double> featureTravelMultiplier;
    }

    public static class InteractionSettings {
        public Double exchangeChance;
        public Double conflictChance;
        public Double cultureDivergenceCost;
        public Double migrationOnCollapseChance;
    }

    public static class RuinSettings {
        public Double settlementCollapseRuinChance;
        public Double wildernessBattlefieldChance;
        public Double wildernessMigrationCampChance;
        public Double wildernessNaturalSiteChance;
        public Double minWildernessRuinSpacing;
    }

    public static class BorderSettings {
        public Integer sampleGridResolution;
        public Double coreInfluenceStrength;
        public Double distanceDecayPower;
        public Double minClaimThreshold;
        public Boolean emitCultureFrontiers;
        public Boolean emitWildernessEdges;
    }

    public static WorldSpaceConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    public double resolveSuitability(
            String biomeType,
            Iterable<String> resourceTags,
            Iterable<String> terrainFeatures
    ) {
        double score = settlements.biomeSuitability.getOrDefault(
                biomeType,
                settlements.defaultSuitability
        );
        if (resourceTags != null) {
            for (String tag : resourceTags) {
                score += settlements.resourceSuitabilityBonus.getOrDefault(tag, 0.0);
            }
        }
        if (terrainFeatures != null) {
            for (String feature : terrainFeatures) {
                score += settlements.featureSuitabilityBonus.getOrDefault(feature, 0.0);
            }
        }
        return Math.max(0.0, Math.min(1.0, score));
    }

    public double resolveTravelMultiplier(Iterable<String> terrainFeatures) {
        double multiplier = 1.0;
        if (terrainFeatures != null) {
            for (String feature : terrainFeatures) {
                multiplier *= connectivity.featureTravelMultiplier.getOrDefault(feature, 1.0);
            }
        }
        return multiplier;
    }

    private static void validate(WorldSpaceConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(cfg.worldExtent),
                FILE_NAME, path, "worldExtent must be finite and > 0.", downloadUrl
        );

        SettlementSettings s = cfg.settlements;
        HistoryConfigManager.require(s != null, FILE_NAME, path, "settlements section is required.", downloadUrl);
        HistoryConfigManager.require(
                s.minInitialSettlements != null && s.maxInitialSettlements != null
                        && s.minInitialSettlements > 0 && s.maxInitialSettlements >= s.minInitialSettlements,
                FILE_NAME, path, "Require 0 < minInitialSettlements <= maxInitialSettlements.", downloadUrl
        );
        HistoryConfigManager.require(
                isNonNegative(s.minSpacing) && s.minSpacing < cfg.worldExtent,
                FILE_NAME, path, "Require 0 <= minSpacing < worldExtent.", downloadUrl
        );
        HistoryConfigManager.require(
                isUnit(s.minSuitability) && isUnit(s.defaultSuitability),
                FILE_NAME, path, "minSuitability and defaultSuitability must be in [0, 1].", downloadUrl
        );
        HistoryConfigManager.require(
                s.biomeSuitability != null
                        && s.resourceSuitabilityBonus != null
                        && s.featureSuitabilityBonus != null,
                FILE_NAME, path, "Suitability maps must not be null.", downloadUrl
        );

        ConnectivitySettings c = cfg.connectivity;
        HistoryConfigManager.require(c != null, FILE_NAME, path, "connectivity section is required.", downloadUrl);
        HistoryConfigManager.require(
                c.maxNeighborsPerRegion != null && c.maxNeighborsPerRegion > 0,
                FILE_NAME, path, "maxNeighborsPerRegion must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(c.maxEdgeDistance) && isPositive(c.defaultTravelCost),
                FILE_NAME, path, "maxEdgeDistance and defaultTravelCost must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                c.featureTravelMultiplier != null
                        && c.featureTravelMultiplier.values().stream().allMatch(WorldSpaceConfig::isPositive),
                FILE_NAME, path, "featureTravelMultiplier values must all be > 0.", downloadUrl
        );

        InteractionSettings i = cfg.interaction;
        HistoryConfigManager.require(i != null, FILE_NAME, path, "interaction section is required.", downloadUrl);
        HistoryConfigManager.require(
                isUnit(i.exchangeChance) && isUnit(i.conflictChance)
                        && (i.exchangeChance + i.conflictChance <= 1.0),
                FILE_NAME, path, "exchangeChance and conflictChance must be in [0, 1] and sum to <= 1.0.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(i.cultureDivergenceCost) && isUnit(i.migrationOnCollapseChance),
                FILE_NAME, path, "Invalid cultureDivergenceCost or migrationOnCollapseChance.", downloadUrl
        );

        RuinSettings r = cfg.ruins;
        HistoryConfigManager.require(r != null, FILE_NAME, path, "ruins section is required.", downloadUrl);
        HistoryConfigManager.require(
                isUnit(r.settlementCollapseRuinChance)
                        && isUnit(r.wildernessBattlefieldChance)
                        && isUnit(r.wildernessMigrationCampChance)
                        && isUnit(r.wildernessNaturalSiteChance),
                FILE_NAME, path, "All ruin probabilities must be in [0, 1].", downloadUrl
        );
        HistoryConfigManager.require(
                isNonNegative(r.minWildernessRuinSpacing),
                FILE_NAME, path, "minWildernessRuinSpacing must be >= 0.", downloadUrl
        );

        BorderSettings b = cfg.borders;
        HistoryConfigManager.require(b != null, FILE_NAME, path, "borders section is required.", downloadUrl);
        HistoryConfigManager.require(
                b.sampleGridResolution != null && b.sampleGridResolution >= 8,
                FILE_NAME, path, "sampleGridResolution must be >= 8.", downloadUrl
        );
        HistoryConfigManager.require(
                isPositive(b.coreInfluenceStrength)
                        && isPositive(b.distanceDecayPower)
                        && isNonNegative(b.minClaimThreshold),
                FILE_NAME, path, "Invalid border influence parameters.", downloadUrl
        );
        HistoryConfigManager.require(
                b.emitCultureFrontiers != null && b.emitWildernessEdges != null,
                FILE_NAME, path, "emitCultureFrontiers and emitWildernessEdges are required.", downloadUrl
        );
    }

    private static boolean isUnit(Double value) {
        return value != null && Double.isFinite(value) && value >= 0.0 && value <= 1.0;
    }

    private static boolean isPositive(Double value) {
        return value != null && Double.isFinite(value) && value > 0.0;
    }

    private static boolean isNonNegative(Double value) {
        return value != null && Double.isFinite(value) && value >= 0.0;
    }
}
