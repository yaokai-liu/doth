package loi.doth.history.engine.generation.config;

import loi.doth.history.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class GeographyGenConfig {
    public static final String FILE_NAME = "geography.gen.cfg.json";
    public static final ConfigSpec<GeographyGenConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, GeographyGenConfig.class, GeographyGenConfig::validate);

    public Integer schemaVersion;
    public Integer regionCount;
    public Integer minResources;
    public Integer maxResources;
    public Integer minFeatures;
    public Integer maxFeatures;
    public List<String> defaultResources;
    public List<String> defaultFeatures;
    public List<BiomeEntry> biomes;

    public static class BiomeEntry {
        public String id;
        public int weight = 10;
        public boolean replaceDefaults = false;
        public List<String> resources = new ArrayList<>();
        public List<String> features = new ArrayList<>();
    }

    public static GeographyGenConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    public List<String> resolveResources(BiomeEntry biome) {
        Set<String> pool = new LinkedHashSet<>();
        if (!biome.replaceDefaults) {
            pool.addAll(defaultResources);
        }
        if (biome.resources != null) {
            pool.addAll(biome.resources);
        }
        return new ArrayList<>(pool);
    }

    public List<String> resolveFeatures(BiomeEntry biome) {
        Set<String> pool = new LinkedHashSet<>();
        if (!biome.replaceDefaults) {
            pool.addAll(defaultFeatures);
        }
        if (biome.features != null) {
            pool.addAll(biome.features);
        }
        return new ArrayList<>(pool);
    }

    private static void validate(GeographyGenConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.regionCount != null && cfg.regionCount > 0,
                FILE_NAME, path, "regionCount must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minResources != null && cfg.maxResources != null
                        && cfg.minResources >= 0 && cfg.maxResources >= cfg.minResources,
                FILE_NAME, path, "Require 0 <= minResources <= maxResources.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minFeatures != null && cfg.maxFeatures != null
                        && cfg.minFeatures >= 0 && cfg.maxFeatures >= cfg.minFeatures,
                FILE_NAME, path, "Require 0 <= minFeatures <= maxFeatures.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.defaultResources != null && !cfg.defaultResources.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.defaultResources),
                FILE_NAME, path, "defaultResources must be a non-empty list of strings.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.defaultFeatures != null && !cfg.defaultFeatures.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.defaultFeatures),
                FILE_NAME, path, "defaultFeatures must be a non-empty list of strings.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.biomes != null && !cfg.biomes.isEmpty(),
                FILE_NAME, path, "biomes must contain at least one entry.", downloadUrl
        );

        for (int i = 0; i < cfg.biomes.size(); i++) {
            BiomeEntry entry = cfg.biomes.get(i);
            HistoryConfigManager.require(
                    entry != null && entry.id != null && !entry.id.isBlank() && entry.weight > 0,
                    FILE_NAME, path, "biomes[" + i + "] requires a non-blank id and weight > 0.", downloadUrl
            );
            HistoryConfigManager.require(
                    (entry.resources == null || !HistoryConfigManager.hasBlank(entry.resources))
                            && (entry.features == null || !HistoryConfigManager.hasBlank(entry.features)),
                    FILE_NAME, path, "biomes[" + i + "] contains blank resource or feature tags.", downloadUrl
            );
            HistoryConfigManager.require(
                    !entry.replaceDefaults
                            || (entry.resources != null && !entry.resources.isEmpty()
                            && entry.features != null && !entry.features.isEmpty()),
                    FILE_NAME, path,
                    "biomes[" + i + "] sets replaceDefaults=true but lacks resources or features.",
                    downloadUrl
            );
        }
    }
}
