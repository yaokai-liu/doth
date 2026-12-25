package loi.doth.world.data;

import loi.doth.config.CivilizationConfig;
import loi.doth.config.GeographyGenConfig;
import loi.doth.world.data.Phonology.BiomeStyle;
import loi.doth.world.engine.generation.ChunkFieldSampler;

import java.util.List;
import java.util.Objects;

public class Settlement {

    /** 单个据点在某个纪元的供需与规模快照 */
    public record EraSiteMetrics(
            int era,
            double population,
            double techLevel,
            double perCapitaAvailable,
            double perCapitaConsumption,
            double carryingCapacity,
            boolean contracting,
            boolean discoveredNewResource,
            double scaleFactor
    ) {
    }

    /** 无限网格播种出的确定性聚落点 */
    public record SettlementPoint(
            String settlementId,
            String polityId,
            String cultureId,
            int cellX,
            int cellZ,
            double chunkX,
            double chunkZ,
            ChunkFieldSampler.BiomeBand biome,
            BiomeStyle style,
            long seed
    ) {
    }

    /** 带有逐纪元供需轨迹的聚落生命周期 */
    public record SettlementLifecycle(
            SettlementPoint point,
            int foundedEra,
            int peakEra,
            int collapsedEra,
            List<EraSiteMetrics> eraMetrics
    ) {
        public boolean isActiveAt(int era) {
            if (era < foundedEra || (collapsedEra != -1 && era > collapsedEra)) {
                return false;
            }
            EraSiteMetrics m = metricsAt(era);
            return m == null || m.population() >= 1.0;
        }

        public double expansionFactorAt(int era) {
            EraSiteMetrics m = metricsAt(era);
            return m != null ? m.scaleFactor() : 0.0;
        }

        public EraSiteMetrics metricsAt(int era) {
            int idx = era - foundedEra;
            if (eraMetrics == null || idx < 0 || idx >= eraMetrics.size()) {
                return null;
            }
            return eraMetrics.get(idx);
        }
    }

    /** 单个区块在指定纪元下的存活政权、文化归属与量化高程 */
    public record ChunkEraState(
            ChunkFieldSampler.BiomeBand biome,
            SettlementLifecycle activePolity,
            SettlementLifecycle culturalPresence,
            int elevationMilli
    ) {
        public ChunkEraState(
                ChunkFieldSampler.BiomeBand biome,
                SettlementLifecycle activePolity,
                SettlementLifecycle culturalPresence
        ) {
            this(biome, activePolity, culturalPresence, 0);
        }
    }

    /** 聚落分布、迁徙排斥与疆域辐射参数 */
    public record SettlementFieldParams(
            int cellSizeChunks,
            double minSpacingChunks,
            double minSuitability,
            double spawnChance,
            double influenceScaleChunks,
            double minClaimThreshold,
            double initialInfluenceFactor,
            double resourceWeight,
            double minOutpostDistance,
            double maxOutpostDistance,
            double ownTerritoryPenalty,
            double foreignTerritoryPenalty,
            double territoryCheckRadius
    ) {
        public static SettlementFieldParams defaults() {
            return new SettlementFieldParams(
                    40,
                    72.0,
                    0.28,
                    0.84,
                    22.0,
                    0.34,
                    0.44,
                    0.62,
                    22.0,
                    84.0,
                    0.36,
                    0.78,
                    56.0
            );
        }

        public static SettlementFieldParams fromConfig(CivilizationConfig cfg) {
            return fromConfig(null, cfg);
        }

        public static SettlementFieldParams fromConfig(GeographyGenConfig geoCfg, CivilizationConfig cfg) {
            Objects.requireNonNull(cfg, "cfg must not be null");
            CivilizationConfig.SettlementSettings st = Objects.requireNonNull(
                    cfg.settlements, "cfg.settlements must not be null"
            );
            CivilizationConfig.MigrationSettings mg = Objects.requireNonNull(
                    cfg.migration, "cfg.migration must not be null"
            );
            double resolvedResourceWeight = st.resourceWeight;
            if (geoCfg != null && geoCfg.sampler != null && geoCfg.sampler.resourceVeinWeight != null) {
                resolvedResourceWeight = Math.clamp(
                        st.resourceWeight * 0.65 + geoCfg.sampler.resourceVeinWeight * 0.35,
                        0.0,
                        1.0
                );
            }
            return new SettlementFieldParams(
                    st.cellSizeChunks,
                    st.minSpacingChunks,
                    st.minSuitability,
                    st.spawnChance,
                    st.influenceScaleChunks,
                    st.minClaimThreshold,
                    st.initialInfluenceFactor,
                    resolvedResourceWeight,
                    mg.minOutpostDistance,
                    mg.maxOutpostDistance,
                    mg.ownTerritoryPenalty,
                    mg.foreignTerritoryPenalty,
                    mg.territoryCheckRadius
            );
        }
    }
}
