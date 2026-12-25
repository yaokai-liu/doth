package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;
import loi.doth.world.data.Geography.TerrainParams;
import loi.doth.world.engine.generation.ResourceCatalog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GeographyGenConfig {
    public static final String FILE_NAME = "geography.gen.cfg.json";
    public static final ConfigSpec<GeographyGenConfig> SPEC =
            ConfigManager.register(FILE_NAME, GeographyGenConfig.class, GeographyGenConfig::validate);

    public Integer schemaVersion;
    public Integer regionCount;
    public Integer minResources;
    public Integer maxResources;
    public Integer minFeatures;
    public Integer maxFeatures;
    public List<String> defaultResources;
    public List<String> defaultFeatures;
    public List<BiomeEntry> biomes;
    public List<ResourceCatalog.ResourceRule> resourceKinds = List.of();
    public TerrainSettings terrain = new TerrainSettings();
    public SamplerSettings sampler;

    public ResourceCatalog resourceCatalog() {
        return ResourceCatalog.fromRules(resourceKinds);
    }

    public TerrainParams terrainParams() {
        return terrain != null ? terrain.toParams() : TerrainParams.defaults();
    }

    public static class SamplerSettings {
        public Map<String, Double> biomeSuitability;
        public Double continentalFreq;
        public Double tempFreq;
        public Double tempOffsetX;
        public Double tempOffsetZ;
        public Double frostFreq;
        public Double frostOffsetX;
        public Double frostOffsetZ;
        public Double oceanThreshold;
        public Double coastThreshold;
        public Double iceTempThreshold;
        public Double iceFrostThreshold;
        public Double desertTempThreshold;
        public Double mountainContinentalThreshold;
        public Double forestFrostThreshold;
        public Integer fbmOctaves;
        public Double fbmInitialAmp;
        public Double fbmLacunarity;
        public Double fbmGain;
        public Double preferredStyleCost;
        public Double nonMaritimeOceanCost;
        public Double mountainCost;
        public Double defaultBiomeCost;
        public Double warpFreq;
        public Double warpAmplitude;
        public Double resourceVeinFreq;
        public Double resourceVeinOffsetX;
        public Double resourceVeinOffsetZ;
        public Double resourceVeinWeight;
        public Map<String, Double> biomeResourceBonus;
    }

    public static final class TerrainSettings {
        public int regionChunks = 512;
        public int cellChunks = 2;
        public int padCells = 24;
        public int prehistoryTicks = 240;
        public int geoTicksPerEra = 4;
        public int checkpointInterval = 20;
        public int shallowWaterElevMilli = -15;
        public int deepOceanElevMilli = -95;
        public double elevFrequency = 0.0028;
        public double plateFrequency = 0.0019;
        public double tempFrequency = 0.0025;
        public double moistureFrequency = 0.0031;
        public double warpFrequency = 0.0026;
        public double warpAmplitudeChunks = 64.0;
        public double tectonicScale = 0.042;
        public int fbmOctaves = 6;
        public double fbmBaseAmp = 0.56;
        public double fbmLacunarity = 2.08;
        public double fbmGain = 0.51;

        public TerrainParams toParams() {
            return new TerrainParams(
                    regionChunks,
                    cellChunks,
                    padCells,
                    prehistoryTicks,
                    geoTicksPerEra,
                    checkpointInterval,
                    shallowWaterElevMilli,
                    deepOceanElevMilli,
                    elevFrequency,
                    plateFrequency,
                    tempFrequency,
                    moistureFrequency,
                    warpFrequency,
                    warpAmplitudeChunks,
                    tectonicScale,
                    fbmOctaves,
                    fbmBaseAmp,
                    fbmLacunarity,
                    fbmGain
            );
        }
    }

    public static class BiomeEntry {
        public String id;
        public int weight = 10;
        public boolean replaceDefaults = false;
        public List<String> resources = new ArrayList<>();
        public List<String> features = new ArrayList<>();
    }

    public static GeographyGenConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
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
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        ConfigManager.require(
                cfg.regionCount != null && cfg.regionCount > 0,
                FILE_NAME, path, "regionCount must be > 0.", downloadUrl
        );
        ConfigManager.require(
                cfg.minResources != null && cfg.maxResources != null
                        && cfg.minResources >= 0 && cfg.maxResources >= cfg.minResources,
                FILE_NAME, path, "Require 0 <= minResources <= maxResources.", downloadUrl
        );
        ConfigManager.require(
                cfg.minFeatures != null && cfg.maxFeatures != null
                        && cfg.minFeatures >= 0 && cfg.maxFeatures >= cfg.minFeatures,
                FILE_NAME, path, "Require 0 <= minFeatures <= maxFeatures.", downloadUrl
        );
        ConfigManager.require(
                cfg.defaultResources != null && !cfg.defaultResources.isEmpty()
                        && !ConfigManager.hasBlank(cfg.defaultResources),
                FILE_NAME, path, "defaultResources must be a non-empty list of strings.", downloadUrl
        );
        ConfigManager.require(
                cfg.defaultFeatures != null && !cfg.defaultFeatures.isEmpty()
                        && !ConfigManager.hasBlank(cfg.defaultFeatures),
                FILE_NAME, path, "defaultFeatures must be a non-empty list of strings.", downloadUrl
        );
        ConfigManager.require(
                cfg.biomes != null && !cfg.biomes.isEmpty(),
                FILE_NAME, path, "biomes must contain at least one entry.", downloadUrl
        );

        for (int i = 0; i < cfg.biomes.size(); i++) {
            BiomeEntry entry = cfg.biomes.get(i);
            ConfigManager.require(
                    entry != null && entry.id != null && !entry.id.isBlank() && entry.weight > 0,
                    FILE_NAME, path, "biomes[" + i + "] requires a non-blank id and weight > 0.", downloadUrl
            );
            ConfigManager.require(
                    (entry.resources == null || !ConfigManager.hasBlank(entry.resources))
                            && (entry.features == null || !ConfigManager.hasBlank(entry.features)),
                    FILE_NAME, path, "biomes[" + i + "] contains blank resource or feature tags.", downloadUrl
            );
            ConfigManager.require(
                    !entry.replaceDefaults
                            || (entry.resources != null && !entry.resources.isEmpty()
                            && entry.features != null && !entry.features.isEmpty()),
                    FILE_NAME, path,
                    "biomes[" + i + "] sets replaceDefaults=true but lacks resources or features.",
                    downloadUrl
            );
        }

        SamplerSettings sa = cfg.sampler;
        ConfigManager.require(
                sa != null && sa.biomeSuitability != null && sa.biomeResourceBonus != null,
                FILE_NAME, path, "sampler section and biome maps are required.", downloadUrl
        );
        ConfigManager.require(
                sa.fbmOctaves != null && sa.fbmOctaves >= 1
                        && isPositive(sa.continentalFreq) && isPositive(sa.tempFreq) && isPositive(sa.frostFreq)
                        && isPositive(sa.preferredStyleCost) && isPositive(sa.nonMaritimeOceanCost)
                        && isPositive(sa.mountainCost) && isPositive(sa.defaultBiomeCost)
                        && isNonNegative(sa.warpAmplitude) && isUnit(sa.resourceVeinWeight),
                FILE_NAME, path, "Invalid sampler noise, cost or resource parameters.", downloadUrl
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
