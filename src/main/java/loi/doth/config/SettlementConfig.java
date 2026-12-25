package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.Map;

public class SettlementConfig {
    public static final String FILE_NAME = "settlement.cfg.json";
    public static final ConfigSpec<SettlementConfig> SPEC =
            ConfigManager.register(FILE_NAME, SettlementConfig.class, SettlementConfig::validate);

    public Integer schemaVersion = 1;
    public Double biomeWeight = 0.65;
    public Double richnessWeight = 0.35;
    public Double diversityBonusWeight = 0.25;
    public Integer diversityFullKinds = 4;
    public Integer minWaterElevMilli = -20;
    public Integer idealMaxElevMilli = 180;
    public Double highElevFalloffSpan = 420.0;
    public Double minHighElevFactor = 0.20;
    public Double slopePenaltyScale = 90.0;
    public Double maxSlopePenalty = 0.55;
    public Double roundOneJitter = 0.04;
    public Integer minManhattanChunks = 32;
    public Map<String, Double> biomeSuitability = Map.ofEntries(
            Map.entry("PLAINS", 0.92),
            Map.entry("FOREST", 0.80),
            Map.entry("COAST", 0.78),
            Map.entry("STEPPE", 0.72),
            Map.entry("TAIGA", 0.58),
            Map.entry("MOUNTAINS", 0.52),
            Map.entry("DESERT", 0.48),
            Map.entry("ICE_CAVES", 0.44),
            Map.entry("VOLCANIC", 0.38),
            Map.entry("TUNDRA", 0.34),
            Map.entry("OCEAN", 0.0)
    );

    public static SettlementConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    private static void validate(SettlementConfig cfg, Path path, String url) {
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url
        );
        ConfigManager.require(
                isNonNegative(cfg.biomeWeight)
                        && isNonNegative(cfg.richnessWeight)
                        && (cfg.biomeWeight + cfg.richnessWeight) > 0.0
                        && isNonNegative(cfg.diversityBonusWeight)
                        && cfg.diversityFullKinds != null && cfg.diversityFullKinds >= 1,
                FILE_NAME, path, "Invalid biome, richness or diversity weights.", url
        );
        ConfigManager.require(
                cfg.minWaterElevMilli != null
                        && cfg.idealMaxElevMilli != null
                        && cfg.idealMaxElevMilli >= cfg.minWaterElevMilli
                        && isPositive(cfg.highElevFalloffSpan)
                        && isUnit(cfg.minHighElevFactor),
                FILE_NAME, path, "Invalid elevation scoring parameters.", url
        );
        ConfigManager.require(
                isPositive(cfg.slopePenaltyScale)
                        && isUnit(cfg.maxSlopePenalty)
                        && isNonNegative(cfg.roundOneJitter)
                        && cfg.minManhattanChunks != null && cfg.minManhattanChunks >= 2,
                FILE_NAME, path, "Invalid slope penalty or spacing parameters.", url
        );
        ConfigManager.require(
                cfg.biomeSuitability != null && !cfg.biomeSuitability.isEmpty(),
                FILE_NAME, path, "biomeSuitability map is required.", url
        );
        for (Map.Entry<String, Double> entry : cfg.biomeSuitability.entrySet()) {
            Double v = entry.getValue();
            ConfigManager.require(
                    entry.getKey() != null && !entry.getKey().isBlank() && isUnit(v),
                    FILE_NAME, path,
                    "Invalid biomeSuitability entry: " + entry.getKey(),
                    url
            );
        }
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
