package loi.doth.world.data;

import java.util.ArrayList;
import java.util.List;

public class Geography {
    private final String regionId;
    private final String biomeType;
    private final List<String> resourceTags;
    private final List<String> terrainFeatures;
    private final List<String> polityOwners;

    public Geography(String regionId, String biomeType) {
        this.regionId = regionId;
        this.biomeType = biomeType;
        this.resourceTags = new ArrayList<>();
        this.terrainFeatures = new ArrayList<>();
        this.polityOwners = new ArrayList<>();
    }

    public String getRegionId() { return regionId; }
    public String getBiomeType() { return biomeType; }
    public List<String> getResourceTags() { return resourceTags; }
    public List<String> getTerrainFeatures() { return terrainFeatures; }
    public List<String> getPolityOwners() { return polityOwners; }

    public record ResourceDeposit(
            String depositId,
            double chunkX,
            double chunkZ,
            double baseReserve,
            double hiddenReserve,
            double unlockTechLevel,
            double maxAnnualYield,
            double techYieldMultiplier,
            String ownerPolityId,
            String kind
    ) {
        public ResourceDeposit(
                String depositId,
                double chunkX,
                double chunkZ,
                double baseReserve,
                double hiddenReserve,
                double unlockTechLevel,
                double maxAnnualYield,
                double techYieldMultiplier,
                String ownerPolityId
        ) {
            this(
                    depositId,
                    chunkX,
                    chunkZ,
                    baseReserve,
                    hiddenReserve,
                    unlockTechLevel,
                    maxAnnualYield,
                    techYieldMultiplier,
                    ownerPolityId,
                    "GRAIN"
            );
        }

        public double availableSupply(double remainingReserve, double techLevel) {
            double effectiveReserve = Math.max(0.0, remainingReserve);
            if (effectiveReserve <= 0.0) {
                return 0.0;
            }
            double techMultiplier = 1.0 + techLevel * techYieldMultiplier;
            return Math.min(effectiveReserve, maxAnnualYield * techMultiplier);
        }
    }
    public record TerrainParams(
            int regionChunks,
            int cellChunks,
            int padCells,
            int prehistoryTicks,
            int geoTicksPerEra,
            int checkpointInterval,
            int shallowWaterElevMilli,
            int deepOceanElevMilli,
            double elevFrequency,
            double plateFrequency,
            double tempFrequency,
            double moistureFrequency,
            double warpFrequency,
            double warpAmplitudeChunks,
            double tectonicScale,
            int fbmOctaves,
            double fbmBaseAmp,
            double fbmLacunarity,
            double fbmGain
    ) {
        public TerrainParams {
            cellChunks = normalizeCellChunks(cellChunks);
            int rawRegion = Math.max(64, regionChunks);
            regionChunks = Math.max(cellChunks, (rawRegion / cellChunks) * cellChunks);
            padCells = Math.clamp(padCells, 4, 64);
            prehistoryTicks = Math.max(20, prehistoryTicks);
            geoTicksPerEra = Math.max(1, geoTicksPerEra);
            checkpointInterval = Math.max(1, checkpointInterval);
            deepOceanElevMilli = Math.clamp(deepOceanElevMilli, -1000, 1200);
            shallowWaterElevMilli = Math.clamp(shallowWaterElevMilli, deepOceanElevMilli, 1200);
            elevFrequency = Math.max(1e-5, elevFrequency);
            plateFrequency = Math.max(1e-5, plateFrequency);
            tempFrequency = Math.max(1e-5, tempFrequency);
            moistureFrequency = Math.max(1e-5, moistureFrequency);
            warpFrequency = Math.max(1e-5, warpFrequency);
            warpAmplitudeChunks = Math.max(0.0, warpAmplitudeChunks);
            tectonicScale = Math.max(0.0, tectonicScale);
            fbmOctaves = Math.clamp(fbmOctaves, 1, 8);
            fbmBaseAmp = Math.max(0.05, fbmBaseAmp);
            fbmLacunarity = Math.max(1.1, fbmLacunarity);
            fbmGain = Math.clamp(fbmGain, 0.1, 0.9);
        }

        public static TerrainParams defaults() {
            return new TerrainParams(
                    512,
                    2,
                    24,
                    240,
                    4,
                    20,
                    -15,
                    -95,
                    0.00085,
                    0.00055,
                    0.00075,
                    0.00095,
                    0.0009,
                    90.0,
                    0.028,
                    5,
                    0.52,
                    2.04,
                    0.49
            );
        }

        public int innerSize() {
            return regionChunks / cellChunks;
        }

        public int gridSize() {
            return innerSize() + padCells * 2;
        }

        private static int normalizeCellChunks(int raw) {
            if (raw <= 1) return 1;
            if (raw <= 2) return 2;
            if (raw <= 4) return 4;
            return 8;
        }
    }
}
