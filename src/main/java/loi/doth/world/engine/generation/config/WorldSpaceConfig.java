package loi.doth.world.engine.generation.config;

import loi.doth.world.engine.generation.config.HistoryConfigManager.ConfigSpec;
import loi.doth.world.engine.generation.config.HistoryConfigManager;

import java.nio.file.Path;
import java.util.Map;

public class WorldSpaceConfig {
    public static final String FILE_NAME = "worldspace.cfg.json";
    public static final ConfigSpec<WorldSpaceConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, WorldSpaceConfig.class, WorldSpaceConfig::validate);

    public Integer schemaVersion;
    public SamplerSettings sampler;
    public SettlementSettings settlements;
    public MigrationSettings migration;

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

    public static class SettlementSettings {
        public Integer cellSizeChunks;
        public Double minSpacingChunks;
        public Double minSuitability;
        public Double spawnChance;
        public Double cellMargin;
        public Double resourceWeight;
        public Double priorityScoreWeight;
        public Double priorityJitterWeight;
        public Double influenceScaleChunks;
        public Double minClaimThreshold;
        public Double initialInfluenceFactor;
    }

    public static class MigrationSettings {
        public Double minOutpostDistance;
        public Double maxOutpostDistance;
        public Integer outpostAttempts;
        public Double ownTerritoryPenalty;
        public Double foreignTerritoryPenalty;
        public Double territoryCheckRadius;
        public Double minPresenceFactor;
        public Double minSiteWeight;
        public Double pushMaturityWeight;
        public Double pushForeignWeight;
        public Double pullGainScale;
        public Double baseMigrationChance;
        public Double migrationPushCoeff;
        public Double migrationPullCoeff;
        public Double minMigrationChance;
        public Double maxMigrationChance;
    }

    public static WorldSpaceConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    private static void validate(WorldSpaceConfig cfg, Path path, String url) {
        HistoryConfigManager.require(cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url);

        SamplerSettings sa = cfg.sampler;
        HistoryConfigManager.require(sa != null && sa.biomeSuitability != null && sa.biomeResourceBonus != null,
                FILE_NAME, path, "sampler section and biome maps are required.", url);
        HistoryConfigManager.require(sa.fbmOctaves != null && sa.fbmOctaves >= 1
                        && isPositive(sa.continentalFreq) && isPositive(sa.tempFreq) && isPositive(sa.frostFreq)
                        && isPositive(sa.preferredStyleCost) && isPositive(sa.nonMaritimeOceanCost)
                        && isPositive(sa.mountainCost) && isPositive(sa.defaultBiomeCost)
                        && isNonNegative(sa.warpAmplitude) && isUnit(sa.resourceVeinWeight),
                FILE_NAME, path, "Invalid sampler noise, cost or resource parameters.", url);

        SettlementSettings st = cfg.settlements;
        HistoryConfigManager.require(st != null && st.cellSizeChunks != null && st.cellSizeChunks >= 16,
                FILE_NAME, path, "settlements.cellSizeChunks must be >= 16.", url);
        HistoryConfigManager.require(isPositive(st.minSpacingChunks)
                        && isUnit(st.minSuitability) && isUnit(st.spawnChance)
                        && st.cellMargin != null && st.cellMargin >= 0.0 && st.cellMargin < 0.45
                        && isUnit(st.resourceWeight)
                        && isNonNegative(st.priorityScoreWeight) && isNonNegative(st.priorityJitterWeight)
                        && isPositive(st.influenceScaleChunks) && isUnit(st.minClaimThreshold)
                        && isUnit(st.initialInfluenceFactor),
                FILE_NAME, path, "Invalid settlements parameters.", url);

        MigrationSettings m = cfg.migration;
        HistoryConfigManager.require(m != null && m.outpostAttempts != null && m.outpostAttempts >= 1,
                FILE_NAME, path, "migration.outpostAttempts must be >= 1.", url);
        HistoryConfigManager.require(isNonNegative(m.minOutpostDistance)
                        && isPositive(m.maxOutpostDistance)
                        && m.maxOutpostDistance >= m.minOutpostDistance
                        && isUnit(m.ownTerritoryPenalty) && isUnit(m.foreignTerritoryPenalty)
                        && isPositive(m.territoryCheckRadius) && isUnit(m.minPresenceFactor)
                        && isNonNegative(m.minSiteWeight)
                        && isUnit(m.minMigrationChance) && isUnit(m.maxMigrationChance)
                        && m.minMigrationChance <= m.maxMigrationChance,
                FILE_NAME, path, "Invalid migration parameters.", url);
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