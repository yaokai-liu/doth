package loi.doth.world.engine.generation;

import loi.doth.world.data.Geography.TerrainParams;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class TerrainSimulator {

    public record BakedSnapshot(
            BiomeBand[] biomes,
            short[] elevationsMilli
    ) {
    }

    private record RegionKey(long geoSeed, int rx, int rz, TerrainParams params) {
    }

    private record SnapshotKey(long geoSeed, int rx, int rz, int checkpointTick, TerrainParams params) {
    }

    private static volatile TerrainParams activeParams = TerrainParams.defaults();

    public static void configure(TerrainParams params) {
        activeParams = params != null ? params : TerrainParams.defaults();
    }

    public static TerrainParams activeParams() {
        return activeParams;
    }

    private static final class GeoState {
        final RegionKey region;
        final TerrainParams p;
        final int innerSize;
        final int padCells;
        final int gridSize;
        final float[] baseElev;
        final float[] baseMoisture;
        final float[] edgeBlend;
        float[] elev;
        float[] nextElev;
        float[] flow;
        float[] temp;
        float[] moisture;
        float[] vx;
        float[] vz;
        int currentTick;

        GeoState(RegionKey region) {
            this.region = region;
            this.p = region.params();
            this.innerSize = p.innerSize();
            this.padCells = p.padCells();
            this.gridSize = p.gridSize();
            int total = gridSize * gridSize;
            this.baseElev = new float[total];
            this.baseMoisture = new float[total];
            this.edgeBlend = new float[total];
            this.elev = new float[total];
            this.nextElev = new float[total];
            this.flow = new float[total];
            this.temp = new float[total];
            this.moisture = new float[total];
            this.vx = new float[total];
            this.vz = new float[total];
            initCrust();
        }

        private void initCrust() {
            long seed = region.geoSeed();
            int cellChunks = p.cellChunks();
            int originCellX = region.rx() * innerSize - padCells;
            int originCellZ = region.rz() * innerSize - padCells;
            float featherSpan = (float) Math.max(1, padCells);

            for (int gz = 0; gz < gridSize; gz++) {
                double wz = (originCellZ + gz) * (double) cellChunks;
                int distZ = Math.min(gz, gridSize - 1 - gz);
                for (int gx = 0; gx < gridSize; gx++) {
                    double wx = (originCellX + gx) * (double) cellChunks;
                    int distX = Math.min(gx, gridSize - 1 - gx);
                    int i = gz * gridSize + gx;

                    double warpX = valueFbm(seed ^ 0x61F1L, wx * p.warpFrequency(), wz * p.warpFrequency(), p)
                            * p.warpAmplitudeChunks();
                    double warpZ = valueFbm(
                            seed ^ 0x71A2L,
                            wx * p.warpFrequency() + 31.0,
                            wz * p.warpFrequency() - 19.0,
                            p
                    ) * p.warpAmplitudeChunks();
                    double sx = wx + warpX;
                    double sz = wz + warpZ;

                    float h0 = (float) valueFbm(seed ^ 0x11A1L, sx * p.elevFrequency(), sz * p.elevFrequency(), p);
                    float m0 = (float) (0.5 + 0.5 * valueFbm(
                            seed ^ 0x51E1L,
                            sx * p.moistureFrequency() - 7.0,
                            sz * p.moistureFrequency() + 15.0,
                            p
                    ));

                    baseElev[i] = h0;
                    baseMoisture[i] = m0;
                    elev[i] = h0;
                    moisture[i] = m0;
                    vx[i] = (float) valueFbm(
                            seed ^ 0x21B1L,
                            wx * p.plateFrequency() + 17.0,
                            wz * p.plateFrequency() - 9.0,
                            p
                    );
                    vz[i] = (float) valueFbm(
                            seed ^ 0x31C1L,
                            wx * p.plateFrequency() - 13.0,
                            wz * p.plateFrequency() + 23.0,
                            p
                    );
                    temp[i] = (float) valueFbm(
                            seed ^ 0x41D1L,
                            wx * p.tempFrequency() + 41.0,
                            wz * p.tempFrequency() - 27.0,
                            p
                    );
                    flow[i] = 1.0f;

                    float t = Math.clamp(Math.min(distX, distZ) / featherSpan, 0.0f, 1.0f);
                    edgeBlend[i] = t * t * (3.0f - 2.0f * t);
                }
            }
        }

        synchronized void advanceTo(int targetTick, Map<SnapshotKey, BakedSnapshot> bakedCache) {
            while (currentTick < targetTick) {
                stepOneTick(currentTick);
                currentTick++;
                boolean shouldBake = currentTick == targetTick
                        || (currentTick >= p.prehistoryTicks() && currentTick % p.checkpointInterval() == 0);
                if (shouldBake) {
                    SnapshotKey snapKey = new SnapshotKey(region.geoSeed(), region.rx(), region.rz(), currentTick, p);
                    bakedCache.computeIfAbsent(snapKey, k -> bakeInnerSnapshot());
                }
            }
        }

        private void stepOneTick(int t) {
            boolean doHydro = (t % 4 == 0);
            float tectonicScale = (float) p.tectonicScale();
            for (int gz = 1; gz < gridSize - 1; gz++) {
                int row = gz * gridSize;
                for (int gx = 1; gx < gridSize - 1; gx++) {
                    int i = row + gx;
                    float h = elev[i];

                    float div = (vx[i + 1] - vx[i - 1]) + (vz[i + gridSize] - vz[i - gridSize]);
                    float tectonicDelta = -div * tectonicScale;

                    float avgNb = (elev[i - 1] + elev[i + 1] + elev[i - gridSize] + elev[i + gridSize]) * 0.25f;
                    float diff = h - avgNb;
                    float thermal = Math.abs(diff) > 0.018f ? -diff * 0.18f : -diff * 0.04f;

                    float updated = h + tectonicDelta + thermal;
                    if (doHydro && h > -0.05f) {
                        int lowest = i;
                        float lowH = h;
                        if (elev[i - 1] < lowH) {
                            lowH = elev[i - 1];
                            lowest = i - 1;
                        }
                        if (elev[i + 1] < lowH) {
                            lowH = elev[i + 1];
                            lowest = i + 1;
                        }
                        if (elev[i - gridSize] < lowH) {
                            lowH = elev[i - gridSize];
                            lowest = i - gridSize;
                        }
                        if (elev[i + gridSize] < lowH) {
                            lowH = elev[i + gridSize];
                            lowest = i + gridSize;
                        }
                        if (lowest != i) {
                            float slope = h - lowH;
                            float carve = Math.min(slope * 0.25f, 0.0012f * Math.min(8.0f, flow[i]));
                            updated -= carve;
                            flow[lowest] = Math.min(12.0f, flow[lowest] + flow[i] * 0.12f);
                        }
                        flow[i] = Math.max(0.5f, flow[i] * 0.88f + moisture[i] * 0.2f);
                    }

                    float blend = edgeBlend[i];
                    float feathered = baseElev[i] + (updated - baseElev[i]) * blend;
                    nextElev[i] = Math.clamp(feathered, -1.0f, 1.2f);
                }
            }
            for (int k = 0; k < gridSize; k++) {
                nextElev[k] = baseElev[k];
                int bottom = (gridSize - 1) * gridSize + k;
                nextElev[bottom] = baseElev[bottom];
                int left = k * gridSize;
                nextElev[left] = baseElev[left];
                int right = k * gridSize + (gridSize - 1);
                nextElev[right] = baseElev[right];
            }
            float[] tmp = elev;
            elev = nextElev;
            nextElev = tmp;

            if (t % 10 == 0) {
                for (int gz = 1; gz < gridSize - 1; gz++) {
                    int row = gz * gridSize;
                    for (int gx = 1; gx < gridSize - 1; gx++) {
                        int i = row + gx;
                        float nbMoist = (moisture[i - 1] + moisture[i + 1]
                                + moisture[i - gridSize] + moisture[i + gridSize]) * 0.25f;
                        float rainShadow = elev[i] > 0.28f ? -0.012f : 0.0f;
                        float riverWet = flow[i] > 2.2f ? 0.015f : 0.0f;
                        float rawMoist = moisture[i] * 0.85f + nbMoist * 0.15f + rainShadow + riverWet;
                        float featheredMoist = baseMoisture[i] + (rawMoist - baseMoisture[i]) * edgeBlend[i];
                        moisture[i] = Math.clamp(featheredMoist, 0.0f, 1.0f);
                    }
                }
            }
        }

        private BakedSnapshot bakeInnerSnapshot() {
            BiomeBand[] biomes = new BiomeBand[innerSize * innerSize];
            short[] heights = new short[innerSize * innerSize];
            for (int lz = 0; lz < innerSize; lz++) {
                int gz = lz + padCells;
                for (int lx = 0; lx < innerSize; lx++) {
                    int gx = lx + padCells;
                    int i = gz * gridSize + gx;
                    int outIdx = lz * innerSize + lx;
                    biomes[outIdx] = classifyBiome(elev[i], flow[i], temp[i], moisture[i]);
                    heights[outIdx] = (short) Math.round(Math.clamp(elev[i], -1.0f, 1.2f) * 1000.0f);
                }
            }
            return new BakedSnapshot(biomes, heights);
        }
    }

    private static final Map<RegionKey, GeoState> LIVE_STATES = new ConcurrentHashMap<>();
    private static final Map<SnapshotKey, BakedSnapshot> SNAPSHOT_CACHE = new ConcurrentHashMap<>();

    private TerrainSimulator() {
    }

    public static boolean isDeepOcean(BiomeBand biome, int elevMilli) {
        return isDeepOcean(biome, elevMilli, activeParams);
    }

    public static boolean isDeepOcean(BiomeBand biome, int elevMilli, TerrainParams params) {
        TerrainParams p = params != null ? params : activeParams;
        return biome == BiomeBand.OCEAN || elevMilli < p.deepOceanElevMilli();
    }

    public static boolean isShallowWaterSite(BiomeBand biome, int elevMilli) {
        return isShallowWaterSite(biome, elevMilli, activeParams);
    }

    public static boolean isShallowWaterSite(BiomeBand biome, int elevMilli, TerrainParams params) {
        TerrainParams p = params != null ? params : activeParams;
        return biome == BiomeBand.COAST && elevMilli < p.shallowWaterElevMilli();
    }

    public static String classifyResourceAt(
            long geoSeed,
            BiomeBand biome,
            int chunkX,
            int chunkZ,
            int elevMilli,
            ResourceCatalog catalog
    ) {
        return catalog.classifyAt(geoSeed, biome, chunkX, chunkZ, elevMilli);
    }

    public static BiomeBand sampleBiomeAtTick(long geoSeed, int chunkX, int chunkZ, int totalGeoTick) {
        return sampleBiomeAtTick(geoSeed, chunkX, chunkZ, totalGeoTick, activeParams);
    }

    public static BiomeBand sampleBiomeAtTick(
            long geoSeed,
            int chunkX,
            int chunkZ,
            int totalGeoTick,
            TerrainParams params
    ) {
        TerrainParams p = params != null ? params : activeParams;
        BakedSnapshot baked = loadSnapshot(geoSeed, chunkX, chunkZ, totalGeoTick, p);
        int lx = Math.floorMod(chunkX, p.regionChunks()) / p.cellChunks();
        int lz = Math.floorMod(chunkZ, p.regionChunks()) / p.cellChunks();
        return baked.biomes()[lz * p.innerSize() + lx];
    }

    /** 双线性插值返回量化后的区块高程（单位：千分之一，范围 [-1000, 1200]） */
    public static int sampleElevationMilliAtTick(long geoSeed, int chunkX, int chunkZ, int totalGeoTick) {
        return sampleElevationMilliAtTick(geoSeed, chunkX, chunkZ, totalGeoTick, activeParams);
    }

    public static int sampleElevationMilliAtTick(
            long geoSeed,
            int chunkX,
            int chunkZ,
            int totalGeoTick,
            TerrainParams params
    ) {
        TerrainParams p = params != null ? params : activeParams;
        int cell = p.cellChunks();
        if (cell <= 1) {
            return sampleGridElevationMilli(geoSeed, chunkX, chunkZ, totalGeoTick, p);
        }
        double gx = (chunkX + 0.5) / cell - 0.5;
        double gz = (chunkZ + 0.5) / cell - 0.5;
        int x0 = (int) Math.floor(gx);
        int z0 = (int) Math.floor(gz);
        double fx = gx - x0;
        double fz = gz - z0;

        int h00 = sampleGridElevationMilli(geoSeed, x0 * cell, z0 * cell, totalGeoTick, p);
        int h10 = sampleGridElevationMilli(geoSeed, (x0 + 1) * cell, z0 * cell, totalGeoTick, p);
        int h01 = sampleGridElevationMilli(geoSeed, x0 * cell, (z0 + 1) * cell, totalGeoTick, p);
        int h11 = sampleGridElevationMilli(geoSeed, (x0 + 1) * cell, (z0 + 1) * cell, totalGeoTick, p);

        double hx0 = h00 + (h10 - h00) * fx;
        double hx1 = h01 + (h11 - h01) * fx;
        return (int) Math.round(hx0 + (hx1 - hx0) * fz);
    }

    private static int sampleGridElevationMilli(
            long geoSeed,
            int chunkX,
            int chunkZ,
            int totalGeoTick,
            TerrainParams p
    ) {
        BakedSnapshot baked = loadSnapshot(geoSeed, chunkX, chunkZ, totalGeoTick, p);
        int lx = Math.floorMod(chunkX, p.regionChunks()) / p.cellChunks();
        int lz = Math.floorMod(chunkZ, p.regionChunks()) / p.cellChunks();
        return baked.elevationsMilli()[lz * p.innerSize() + lx];
    }

    public static void clearCache() {
        LIVE_STATES.clear();
        SNAPSHOT_CACHE.clear();
    }

    private static BakedSnapshot loadSnapshot(
            long geoSeed,
            int chunkX,
            int chunkZ,
            int totalGeoTick,
            TerrainParams p
    ) {
        int safeTick = Math.max(1, totalGeoTick);
        int interval = p.checkpointInterval();
        int bucketTick = ((safeTick + interval - 1) / interval) * interval;
        int regionChunks = p.regionChunks();
        int rx = Math.floorDiv(chunkX, regionChunks);
        int rz = Math.floorDiv(chunkZ, regionChunks);

        SnapshotKey snapKey = new SnapshotKey(geoSeed, rx, rz, bucketTick, p);
        BakedSnapshot baked = SNAPSHOT_CACHE.get(snapKey);
        if (baked == null) {
            GeoState state = LIVE_STATES.computeIfAbsent(new RegionKey(geoSeed, rx, rz, p), GeoState::new);
            state.advanceTo(bucketTick, SNAPSHOT_CACHE);
            baked = SNAPSHOT_CACHE.get(snapKey);
        }
        return baked;
    }

    private static BiomeBand classifyBiome(float h, float f, float t, float m) {
        if (h < -0.10f) {
            return BiomeBand.OCEAN;
        }
        if (h < -0.02f) {
            return BiomeBand.COAST;
        }
        if (h > 0.36f && t > 0.12f) {
            return BiomeBand.VOLCANIC;
        }
        if (h > 0.26f) {
            return (t < -0.16f && m > 0.44f) ? BiomeBand.ICE_CAVES : BiomeBand.MOUNTAINS;
        }
        if (t < -0.22f) {
            return m > 0.48f ? BiomeBand.ICE_CAVES : BiomeBand.TUNDRA;
        }
        if (t < -0.04f && m > 0.42f) {
            return BiomeBand.TAIGA;
        }
        if (h < 0.08f && m > 0.62f && t > 0.02f) {
            return BiomeBand.SWAMP;
        }
        if (f > 3.2f) {
            return BiomeBand.PLAINS;
        }
        if (t > 0.18f && m < 0.36f) {
            return BiomeBand.DESERT;
        }
        if (m < 0.44f) {
            return BiomeBand.STEPPE;
        }
        if (m > 0.54f) {
            return BiomeBand.FOREST;
        }
        return BiomeBand.PLAINS;
    }

    private static double valueFbm(long seed, double x, double z, TerrainParams p) {
        double val = 0.0;
        double amp = p.fbmBaseAmp();
        double freq = 1.0;
        int octaves = p.fbmOctaves();
        double lacunarity = p.fbmLacunarity();
        double gain = p.fbmGain();
        for (int o = 0; o < octaves; o++) {
            val += valueNoise(seed + o * 1013L, x * freq, z * freq) * amp;
            freq *= lacunarity;
            amp *= gain;
        }
        return val;
    }

    private static double valueNoise(long seed, double x, double z) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fz = fz * fz * (3.0 - 2.0 * fz);

        double n00 = hashUnit(seed, x0, z0);
        double n10 = hashUnit(seed, x0 + 1, z0);
        double n01 = hashUnit(seed, x0, z0 + 1);
        double n11 = hashUnit(seed, x0 + 1, z0 + 1);
        double nx0 = n00 + (n10 - n00) * fx;
        double nx1 = n01 + (n11 - n01) * fx;
        return nx0 + (nx1 - nx0) * fz;
    }

    private static double hashUnit(long seed, int x, int z) {
        long h = SeedUtils.mix64(seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xBF58476D1CE4E5B9L));
        return ((h >>> 11) * (1.0 / (1L << 53))) * 2.0 - 1.0;
    }
}
