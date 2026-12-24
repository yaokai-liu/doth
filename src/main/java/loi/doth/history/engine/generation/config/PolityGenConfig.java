package loi.doth.history.engine.generation.config;

import loi.doth.history.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class PolityGenConfig {
    public static final String FILE_NAME = "politygen.cfg.json";
    public static final ConfigSpec<PolityGenConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, PolityGenConfig.class, PolityGenConfig::validate);

    public Integer schemaVersion;
    public Integer eras;
    public Integer minInitialRegions;
    public Integer maxInitialRegions;
    public Double collapseChance;
    public Double expansionChance;
    public Double migrationChance;
    public String fallbackBiomeType;
    public String defaultSubsistence;
    public Map<String, String> biomeSubsistence;
    public List<KeywordSubsistenceRule> biomeKeywordRules;

    public static class KeywordSubsistenceRule {
        public String keyword;
        public String subsistence;
    }

    public static PolityGenConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    public String resolveSubsistence(String biomeType) {
        if (biomeType != null && !biomeType.isBlank()) {
            String exact = biomeSubsistence.get(biomeType);
            if (exact != null) {
                return exact;
            }
            for (KeywordSubsistenceRule rule : biomeKeywordRules) {
                if (biomeType.contains(rule.keyword)) {
                    return rule.subsistence;
                }
            }
        }
        return defaultSubsistence;
    }

    private static void validate(PolityGenConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.eras != null && cfg.eras > 0,
                FILE_NAME, path, "eras must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minInitialRegions != null && cfg.maxInitialRegions != null
                        && cfg.minInitialRegions > 0 && cfg.maxInitialRegions >= cfg.minInitialRegions,
                FILE_NAME, path, "Require 0 < minInitialRegions <= maxInitialRegions.", downloadUrl
        );
        HistoryConfigManager.require(
                validChance(cfg.collapseChance)
                        && validChance(cfg.expansionChance)
                        && validChance(cfg.migrationChance)
                        && (cfg.collapseChance + cfg.expansionChance + cfg.migrationChance <= 1.0),
                FILE_NAME, path, "Event chances must be in [0, 1] and sum to <= 1.0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.fallbackBiomeType != null && !cfg.fallbackBiomeType.isBlank(),
                FILE_NAME, path, "fallbackBiomeType must not be blank.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.defaultSubsistence != null && !cfg.defaultSubsistence.isBlank(),
                FILE_NAME, path, "defaultSubsistence must not be blank.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.biomeSubsistence != null,
                FILE_NAME, path, "biomeSubsistence map is required.", downloadUrl
        );
        for (Map.Entry<String, String> entry : cfg.biomeSubsistence.entrySet()) {
            HistoryConfigManager.require(
                    entry.getKey() != null && !entry.getKey().isBlank()
                            && entry.getValue() != null && !entry.getValue().isBlank(),
                    FILE_NAME, path,
                    "Invalid biomeSubsistence entry: " + entry.getKey() + " -> " + entry.getValue(),
                    downloadUrl
            );
        }
        HistoryConfigManager.require(
                cfg.biomeKeywordRules != null,
                FILE_NAME, path, "biomeKeywordRules list is required.", downloadUrl
        );
        for (int i = 0; i < cfg.biomeKeywordRules.size(); i++) {
            KeywordSubsistenceRule rule = cfg.biomeKeywordRules.get(i);
            HistoryConfigManager.require(
                    rule != null
                            && rule.keyword != null && !rule.keyword.isBlank()
                            && rule.subsistence != null && !rule.subsistence.isBlank(),
                    FILE_NAME, path,
                    "Invalid biomeKeywordRules[" + i + "] entry.",
                    downloadUrl
            );
        }
    }

    private static boolean validChance(Double value) {
        return value != null && Double.isFinite(value) && value >= 0.0 && value <= 1.0;
    }
}
