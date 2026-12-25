package loi.doth.world.data;

import loi.doth.config.ResourceConfig;

public final class Terrain {

    private Terrain() {
    }

    public enum BiomeBand {
        OCEAN,
        COAST,
        PLAINS,
        STEPPE,
        FOREST,
        TAIGA,
        DESERT,
        TUNDRA,
        MOUNTAINS,
        VOLCANIC,
        ICE_CAVES
    }

    public record AreaKey(long geoSeed, int areaX, int areaZ, long quantizedGeoTime) {
    }

    public record AreaField(
            int areaX,
            int areaZ,
            int[] elevMilli,
            float[] temp,
            float[] moisture,
            byte[] biomeOrdinals,
            long[] resourceMasks,
            short[] primaryRuleIndex,
            short[] depthMeters,
            float[] resourceRichness
    ) {
        public int index(int localX, int localZ) {
            return (localZ << 6) | localX;
        }
    }

    public record SampledCell(
            int biomeOrdinal,
            int elevMilli
    ) {
    }

    @FunctionalInterface
    public interface AreaLookup {
        AreaField getOrCompute(long geoSeed, int areaX, int areaZ, double geoTime);
    }

    public record GeoAnomaly(
            String id,
            boolean epochal,
            double centerChunkX,
            double centerChunkZ,
            double radiusChunks,
            int startStep,
            int durationSteps,
            int elevDeltaMilli,
            float tempDelta,
            float moistureDelta,
            double civilizationShock
    ) {
        public double weightAt(double chunkX, double chunkZ, int step) {
            if (step < startStep || step >= startStep + durationSteps) {
                return 0.0;
            }
            double d = Math.hypot(chunkX - centerChunkX, chunkZ - centerChunkZ);
            if (d >= radiusChunks) {
                return 0.0;
            }
            double s = 1.0 - d / radiusChunks;
            s = s * s * (3.0 - 2.0 * s);
            double progress = (step - startStep) / (double) Math.max(1, durationSteps);
            double temporal = progress < 0.85 ? 1.0 : (1.0 - progress) / 0.15;
            return s * temporal;
        }
    }

    public record CompiledTerrainParams(
            int creationTicks,
            int plateCellChunks,
            double plateJitter,
            double plateDriftChunksPerTick,
            double oceanicBaseElev,
            double continentalBaseElev,
            double continentalRatio,
            double convergenceUplift,
            double divergenceRift,
            double transformShearRidge,
            double boundaryWidthChunks,
            double erosionRatePerTick,
            double seaLevelElev,
            double warpFreq,
            double warpAmpChunks,
            double warpDetailFreq,
            double warpDetailAmpChunks,
            double coastBlendWidthChunks,
            double softScaleChunks,
            double reliefBaseFreq,
            double reliefDetailFreq,
            double continentalReliefAmp,
            double continentalBandReliefAmp,
            double oceanicReliefAmp,
            double oceanicBandReliefAmp
    ) {
    }

    public record CompiledResourceRule(
            int index,
            long bit,
            String id,
            float[] biomeWeights,
            int minFormationTick,
            int maxFormationTick,
            int minElevMilli,
            int maxElevMilli,
            int minDepthMeters,
            int maxDepthMeters,
            long requiredCompanionMask,
            int companionRadiusChunks,
            double meanScaleChunks,
            double scaleSpreadRatio,
            ResourceConfig.ScatterMode scatterMode,
            double density,
            long ruleSalt
    ) {
        boolean matchesTimeAndElev(double geoTime, int elevMilli) {
            if (geoTime < minFormationTick) {
                return false;
            }
            if (maxFormationTick >= 0 && geoTime > maxFormationTick) {
                return false;
            }
            return elevMilli >= minElevMilli && elevMilli <= maxElevMilli;
        }
    }
}
