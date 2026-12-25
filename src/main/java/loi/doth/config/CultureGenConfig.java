package loi.doth.config;

import loi.doth.world.data.Phonology.BiomeStyle;
import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class CultureGenConfig {
    public static final String FILE_NAME = "culture.gen.cfg.json";
    public static final ConfigSpec<CultureGenConfig> SPEC =
            ConfigManager.register(FILE_NAME, CultureGenConfig.class, CultureGenConfig::validate);

    public Integer schemaVersion;
    public String defaultPhonologyStyle;
    public Map<String, String> biomePhonologyStyles;
    public List<KeywordStyleRule> biomeKeywordRules;
    public Integer countryNameSyllables;
    public Integer minRootSyllables;
    public Integer maxRootSyllables;
    public List<String> architectureStyles;
    public List<String> defaultDeities;

    public static class KeywordStyleRule {
        public String keyword;
        public String style;
    }

    public static CultureGenConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    public BiomeStyle resolveBiomeStyle(String biomeType) {
        if (biomeType != null && !biomeType.isBlank()) {
            String exact = biomePhonologyStyles.get(biomeType);
            if (exact != null) {
                return BiomeStyle.valueOf(exact);
            }
            for (KeywordStyleRule rule : biomeKeywordRules) {
                if (biomeType.contains(rule.keyword)) {
                    return BiomeStyle.valueOf(rule.style);
                }
            }
        }
        return BiomeStyle.valueOf(defaultPhonologyStyle);
    }

    private static void validate(CultureGenConfig cfg, Path path, String downloadUrl) {
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        ConfigManager.require(
                isValidBiomeStyle(cfg.defaultPhonologyStyle),
                FILE_NAME, path, "Invalid defaultPhonologyStyle: " + cfg.defaultPhonologyStyle, downloadUrl
        );
        ConfigManager.require(
                cfg.biomePhonologyStyles != null,
                FILE_NAME, path, "biomePhonologyStyles map is required.", downloadUrl
        );
        for (Map.Entry<String, String> entry : cfg.biomePhonologyStyles.entrySet()) {
            ConfigManager.require(
                    entry.getKey() != null && !entry.getKey().isBlank() && isValidBiomeStyle(entry.getValue()),
                    FILE_NAME, path,
                    "Invalid biomePhonologyStyles entry: " + entry.getKey() + " -> " + entry.getValue(),
                    downloadUrl
            );
        }
        ConfigManager.require(
                cfg.biomeKeywordRules != null,
                FILE_NAME, path, "biomeKeywordRules list is required.", downloadUrl
        );
        for (int i = 0; i < cfg.biomeKeywordRules.size(); i++) {
            KeywordStyleRule rule = cfg.biomeKeywordRules.get(i);
            ConfigManager.require(
                    rule != null && rule.keyword != null && !rule.keyword.isBlank() && isValidBiomeStyle(rule.style),
                    FILE_NAME, path,
                    "Invalid biomeKeywordRules[" + i + "] entry.",
                    downloadUrl
            );
        }
        ConfigManager.require(
                cfg.countryNameSyllables != null && cfg.countryNameSyllables > 0,
                FILE_NAME, path, "countryNameSyllables must be > 0.", downloadUrl
        );
        ConfigManager.require(
                cfg.minRootSyllables != null && cfg.maxRootSyllables != null
                        && cfg.minRootSyllables > 0 && cfg.maxRootSyllables >= cfg.minRootSyllables,
                FILE_NAME, path, "Require 0 < minRootSyllables <= maxRootSyllables.", downloadUrl
        );
        ConfigManager.require(
                cfg.architectureStyles != null && !cfg.architectureStyles.isEmpty()
                        && !ConfigManager.hasBlank(cfg.architectureStyles),
                FILE_NAME, path, "architectureStyles must be a non-empty list of strings.", downloadUrl
        );
        ConfigManager.require(
                cfg.defaultDeities != null && !cfg.defaultDeities.isEmpty()
                        && !ConfigManager.hasBlank(cfg.defaultDeities),
                FILE_NAME, path, "defaultDeities must be a non-empty list of strings.", downloadUrl
        );
    }

    private static boolean isValidBiomeStyle(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        try {
            BiomeStyle.valueOf(name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
