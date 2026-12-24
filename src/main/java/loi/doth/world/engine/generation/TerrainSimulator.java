package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class TerrainSimulator {

    public static final int DEFAULT_PREHISTORY_TICKS = 1000;
    public static final int DEFAULT_GEO_TICKS_PER_ERA = 4;

    private static final int REGION_CHUNKS = 512;
    private static final int CELL_CHUNKS = 4;
    private static final int INNER_SIZE = REGION_CHUNKS / CELL_CHUNKS;
    private static final int PAD_CELLS = 16;
    private static final int GRID_SIZE = INNER_SIZE + PAD_CELLS * 2;
    private static final int CHECKPOINT_INTERVAL = 20;

    public record BakedSnapshot(
            BiomeBand[] biomes,
            short[] elevationsMilli
    ) {
    }

    private record RegionKey(long geoSeed, int rx, int rz) {
    }

    private record SnapshotKey(long geoSeed, int rx, int rz, int checkpointTick) {
    }

    private static final class GeoState {
        final RegionKey region;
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
            int total = GRID_SIZE * GRID_SIZE;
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
            int originCellX = region.rx() * INNER_SIZE - PAD_CELLS;
            int originCellZ = region.rz() * INNER_SIZE - PAD_CELLS;
            for (int gz = 0; gz < GRID_SIZE; gz++) {
                double wz = (originCellZ + gz) * (double) CELL_CHUNKS;
                for (int gx = 0; gx < GRID_SIZE; gx++) {
                    double wx = (originCellX + gx) * (double) CELL_CHUNKS;
                    int i = gz * GRID_SIZE + gx;
                    elev[i] = (float) valueFbm(seed ^ 0x11A1L, wx * 0.0022, wz * 0.0022);
                    vx[i] = (float) valueFbm(seed ^ 0x21B1L, wx * 0.0016 + 17.0, wz * 0.0016 - 9.0);
                    vz[i] = (float) valueFbm(seed ^ 0x31C1L, wx * 0.0016 - 13.0, wz * 0.0016 + 23.0);
                    temp[i] = (float) valueFbm(seed ^ 0x41D1L, wx * 0.0019 + 41.0, wz * 0.0019 - 27.0);
                    moisture[i] = (float) (0.5 + 0.5 * valueFbm(seed ^ 0x51E1L, wx * 0.0025 - 7.0, wz * 0.0025 + 15.0));
                    flow[i] = 1.0f;
                }
            }
        }

        synchronized void advanceTo(int targetTick, Map<SnapshotKey, BakedSnapshot> bakedCache) {
            while (currentTick < targetTick) {
                stepOneTick(currentTick);
                currentTick++;
                if (currentTick % CHECKPOINT_INTERVAL == 0 || currentTick == targetTick) {
                    SnapshotKey snapKey = new SnapshotKey(region.geoSeed(), region.rx(), region.rz(), currentTick);
                    bakedCache.computeIfAbsent(snapKey, k -> bakeInnerSnapshot());
                }
            }
        }

        private void stepOneTick(int t) {
            boolean doHydro = (t % 4 == 0);
            for (int gz = 1; gz < GRID_SIZE - 1; gz++) {
                int row = gz * GRID_SIZE;
                for (int gx = 1; gx < GRID_SIZE - 1; gx++) {
                    int i = row + gx;
                    float h = elev[i];

                    float div = (vx[i + 1] - vx[i - 1]) + (vz[i + GRID_SIZE] - vz[i - GRID_SIZE]);
                    float tectonicDelta = -div * 0.0014f;

                    float avgNb = (elev[i - 1] + elev[i + 1] + elev[i - GRID_SIZE] + elev[i + GRID_SIZE]) * 0.25f;
                    float diff = h - avgNb;
                    float thermal = Math.abs(diff) > 0.018f ? -diff * 0.09f : -diff * 0.015f;

                    float updated = h + tectonicDelta + thermal;
                    if (doHydro && h > -0.05f) {
                        int lowest = i;
                        float lowH = h;
                        int[] nbs = {i - 1, i + 1, i - GRID_SIZE, i + GRID_SIZE};
                        for (int nb : nbs) {
                            if (elev[nb] < lowH) {
                                lowH = elev[nb];
                                lowest = nb;
                            }
                        }
                        if (lowest != i) {
                            float slope = h - lowH;
                            float carve = Math.min(slope * 0.25f, 0.00045f * Math.min(8.0f, flow[i]));
                            updated -= carve;
                            flow[lowest] = Math.min(12.0f, flow[lowest] + flow[i] * 0.12f);
                        }
                        flow[i] = Math.max(0.5f, flow[i] * 0.88f + moisture[i] * 0.2f);
                    }
                    nextElev[i] = Math.clamp(updated, -1.0f, 1.2f);
                }
            }
            for (int k = 0; k < GRID_SIZE; k++) {
                nextElev[k] = nextElev[GRID_SIZE + k];
                nextElev[(GRID_SIZE - 1) * GRID_SIZE + k] = nextElev[(GRID_SIZE - 2) * GRID_SIZE + k];
                nextElev[k * GRID_SIZE] = nextElev[k * GRID_SIZE + 1];
                nextElev[k * GRID_SIZE + GRID_SIZE - 1] = nextElev[k * GRID_SIZE + GRID_SIZE - 2];
            }
            float[] tmp = elev;
            elev = nextElev;
            nextElev = tmp;

            if (t % 10 == 0) {
                for (int gz = 1; gz < GRID_SIZE - 1; gz++) {
                    int row = gz * GRID_SIZE;
                    for (int gx = 1; gx < GRID_SIZE - 1; gx++) {
                        int i = row + gx;
                        float nbMoist = (moisture[i - 1] + moisture[i + 1]
                                + moisture[i - GRID_SIZE] + moisture[i + GRID_SIZE]) * 0.25f;
                        float rainShadow = elev[i] > 0.28f ? -0.012f : 0.0f;
                        float riverWet = flow[i] > 2.2f ? 0.015f : 0.0f;
                        moisture[i] = Math.clamp(
                                moisture[i] * 0.85f + nbMoist * 0.15f + rainShadow + riverWet,
                                0.0f,
                                1.0f
                        );
                    }
                }
            }
        }

        private BakedSnapshot bakeInnerSnapshot() {
            BiomeBand[] biomes = new BiomeBand[INNER_SIZE * INNER_SIZE];
            short[] heights = new short[INNER_SIZE * INNER_SIZE];
            for (int lz = 0; lz < INNER_SIZE; lz++) {
                int gz = lz + PAD_CELLS;
                for (int lx = 0; lx < INNER_SIZE; lx++) {
                    int gx = lx + PAD_CELLS;
                    int i = gz * GRID_SIZE + gx;
                    int outIdx = lz * INNER_SIZE + lx;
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

    /** 采样指定区块在目标地质总轮次下的群系（支持前史轮次 + 纪元慢速续演） */
    public static BiomeBand sampleBiomeAtTick(long geoSeed, int chunkX, int chunkZ, int totalGeoTick) {
        BakedSnapshot baked = loadSnapshot(geoSeed, chunkX, chunkZ, totalGeoTick);
        int lx = Math.floorMod(chunkX, REGION_CHUNKS) / CELL_CHUNKS;
        int lz = Math.floorMod(chunkZ, REGION_CHUNKS) / CELL_CHUNKS;
        return baked.biomes()[lz * INNER_SIZE + lx];
    }

    /** 返回量化后的区块高程（单位：千分之一，范围 [-1000, 1200]） */
    public static int sampleElevationMilliAtTick(long geoSeed, int chunkX, int chunkZ, int totalGeoTick) {
        BakedSnapshot baked = loadSnapshot(geoSeed, chunkX, chunkZ, totalGeoTick);
        int lx = Math.floorMod(chunkX, REGION_CHUNKS) / CELL_CHUNKS;
        int lz = Math.floorMod(chunkZ, REGION_CHUNKS) / CELL_CHUNKS;
        return baked.elevationsMilli()[lz * INNER_SIZE + lx];
    }

    public static void clearCache() {
        LIVE_STATES.clear();
        SNAPSHOT_CACHE.clear();
    }

    private static BakedSnapshot loadSnapshot(long geoSeed, int chunkX, int chunkZ, int totalGeoTick) {
        int safeTick = Math.max(1, totalGeoTick);
        int bucketTick = ((safeTick + CHECKPOINT_INTERVAL - 1) / CHECKPOINT_INTERVAL) * CHECKPOINT_INTERVAL;
        int rx = Math.floorDiv(chunkX, REGION_CHUNKS);
        int rz = Math.floorDiv(chunkZ, REGION_CHUNKS);

        SnapshotKey snapKey = new SnapshotKey(geoSeed, rx, rz, bucketTick);
        BakedSnapshot baked = SNAPSHOT_CACHE.get(snapKey);
        if (baked == null) {
            GeoState state = LIVE_STATES.computeIfAbsent(new RegionKey(geoSeed, rx, rz), GeoState::new);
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
        if (f > 3.2f && h < 0.36f) {
            return BiomeBand.PLAINS;
        }
        if (h > 0.26f) {
            return (t < -0.18f && m > 0.45f) ? BiomeBand.ICE_CAVES : BiomeBand.MOUNTAINS;
        }
        if (t < -0.22f && m > 0.48f) {
            return BiomeBand.ICE_CAVES;
        }
        if (t > 0.20f && m < 0.44f) {
            return BiomeBand.DESERT;
        }
        if (m > 0.56f) {
            return BiomeBand.FOREST;
        }
        return BiomeBand.PLAINS;
    }

    private static double valueFbm(long seed, double x, double z) {
        double val = 0.0;
        double amp = 0.55;
        double freq = 1.0;
        for (int o = 0; o < 3; o++) {
            val += valueNoise(seed + o * 1013L, x * freq, z * freq) * amp;
            freq *= 2.02;
            amp *= 0.48;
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
