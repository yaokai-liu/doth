package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;

public class CivilizationConfig {
    public static final String FILE_NAME = "civilization.cfg.json";
    public static final ConfigSpec<CivilizationConfig> SPEC =
            ConfigManager.register(FILE_NAME, CivilizationConfig.class, CivilizationConfig::validate);

    public Integer schemaVersion;
    public SettlementSettings settlements;
    public MigrationSettings migration;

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

    public static CivilizationConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    private static void validate(CivilizationConfig cfg, Path path, String url) {
        ConfigManager.require(cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url);

        SettlementSettings st = cfg.settlements;
        ConfigManager.require(st != null && st.cellSizeChunks != null && st.cellSizeChunks >= 16,
                FILE_NAME, path, "settlements.cellSizeChunks must be >= 16.", url);
        ConfigManager.require(isPositive(st.minSpacingChunks)
                        && isUnit(st.minSuitability) && isUnit(st.spawnChance)
                        && st.cellMargin != null && st.cellMargin >= 0.0 && st.cellMargin < 0.45
                        && isUnit(st.resourceWeight)
                        && isNonNegative(st.priorityScoreWeight) && isNonNegative(st.priorityJitterWeight)
                        && isPositive(st.influenceScaleChunks) && isUnit(st.minClaimThreshold)
                        && isUnit(st.initialInfluenceFactor),
                FILE_NAME, path, "Invalid settlements parameters.", url);

        MigrationSettings m = cfg.migration;
        ConfigManager.require(m != null && m.outpostAttempts != null && m.outpostAttempts >= 1,
                FILE_NAME, path, "migration.outpostAttempts must be >= 1.", url);
        ConfigManager.require(isNonNegative(m.minOutpostDistance)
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
