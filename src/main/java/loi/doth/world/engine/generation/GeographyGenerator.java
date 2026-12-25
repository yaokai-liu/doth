package loi.doth.world.engine.generation;

import loi.doth.config.GeographyGenConfig;
import loi.doth.config.GeographyGenConfig.BiomeEntry;
import loi.doth.world.data.Geography;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class GeographyGenerator {

    public static final int MACRO_REGION_CELL_CHUNKS = 320;

    public enum EcoZone {
        MARITIME,
        TEMPERATE_OPEN,
        WOODLAND,
        ARID,
        POLAR,
        HIGHLAND;

        public static EcoZone of(BiomeBand biome) {
            return switch (biome) {
                case OCEAN, COAST, SWAMP -> MARITIME;
                case PLAINS, STEPPE -> TEMPERATE_OPEN;
                case FOREST, TAIGA -> WOODLAND;
                case DESERT -> ARID;
                case TUNDRA, ICE_CAVES -> POLAR;
                case MOUNTAINS, VOLCANIC -> HIGHLAND;
            };
        }

        /** 生态亲和代价倍率：越小越容易归入同一地理地区与原生文化圈 */
        public static double affinityCost(EcoZone a, EcoZone b) {
            if (a == b) {
                return 0.65;
            }
            if (isAdjacentTransition(a, b)) {
                return 1.35;
            }
            return 8.0;
        }

        private static boolean isAdjacentTransition(EcoZone a, EcoZone b) {
            return (a == TEMPERATE_OPEN && b == WOODLAND)
                    || (a == WOODLAND && b == TEMPERATE_OPEN)
                    || (a == TEMPERATE_OPEN && b == MARITIME)
                    || (a == MARITIME && b == TEMPERATE_OPEN)
                    || (a == WOODLAND && b == HIGHLAND)
                    || (a == HIGHLAND && b == WOODLAND)
                    || (a == POLAR && b == HIGHLAND)
                    || (a == HIGHLAND && b == POLAR)
                    || (a == ARID && b == TEMPERATE_OPEN)
                    || (a == TEMPERATE_OPEN && b == ARID);
        }
    }

    public record MacroRegion(
            String regionId,
            EcoZone ecoZone,
            int cellX,
            int cellZ,
            int centerChunkX,
            int centerChunkZ,
            BiomeBand dominantBiome,
            String rootCultureId
    ) {
    }

    public static List<Geography> generateGeography(long seed, GeographyGenConfig config) {
        Random rand = new Random(seed);
        List<Geography> regions = new ArrayList<>();
        Set<Integer> usedIds = new HashSet<>();

        for (int i = 0; i < config.regionCount; i++) {
            BiomeEntry biome = pickWeightedBiome(rand, config.biomes);

            int numericId;
            do {
                numericId = rand.nextInt(10000);
            } while (!usedIds.add(numericId));

            String regionNameKey = "doth.history.geo.geo-" + numericId;
            Geography region = new Geography(regionNameKey, biome.id);

            List<String> resourcePool = config.resolveResources(biome);
            int resourceCount = nextInRange(rand, config.minResources, config.maxResources);
            region.getResourceTags().addAll(pickUnique(rand, resourcePool, resourceCount));

            List<String> featurePool = config.resolveFeatures(biome);
            int featureCount = nextInRange(rand, config.minFeatures, config.maxFeatures);
            region.getTerrainFeatures().addAll(pickUnique(rand, featurePool, featureCount));

            regions.add(region);
        }

        return regions;
    }

    public static MacroRegion resolveMacroRegion(
            long geoSeed,
            BiomeSampler sampler,
            int chunkX,
            int chunkZ,
            int prehistoryTick
    ) {
        BiomeBand localBiome = TerrainSimulator.sampleBiomeAtTick(geoSeed, chunkX, chunkZ, prehistoryTick);
        EcoZone localZone = EcoZone.of(localBiome);

        int baseCx = Math.floorDiv(chunkX, MACRO_REGION_CELL_CHUNKS);
        int baseCz = Math.floorDiv(chunkZ, MACRO_REGION_CELL_CHUNKS);
        double wx = chunkX + ChunkFieldSampler.warpCoord(geoSeed ^ 0x31415L, chunkX, chunkZ, true) * 6.0;
        double wz = chunkZ + ChunkFieldSampler.warpCoord(geoSeed ^ 0x31415L, chunkX, chunkZ, false) * 6.0;

        int bestGx = baseCx;
        int bestGz = baseCz;
        double bestScore = Double.POSITIVE_INFINITY;

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int gx = baseCx + dx;
                int gz = baseCz + dz;
                int[] c = cellSeedCenter(geoSeed, gx, gz);
                BiomeBand seedBiome = TerrainSimulator.sampleBiomeAtTick(geoSeed, c[0], c[1], prehistoryTick);
                double cost = EcoZone.affinityCost(localZone, EcoZone.of(seedBiome));
                double dist = Math.hypot(wx - c[0], wz - c[1]);
                double score = dist * cost;
                if (score < bestScore) {
                    bestScore = score;
                    bestGx = gx;
                    bestGz = gz;
                }
            }
        }

        int[] anchor = mergeSameZoneAnchor(geoSeed, bestGx, bestGz, localZone, prehistoryTick);
        int[] anchorCenter = cellSeedCenter(geoSeed, anchor[0], anchor[1]);
        BiomeBand dominant = TerrainSimulator.sampleBiomeAtTick(
                geoSeed, anchorCenter[0], anchorCenter[1], prehistoryTick
        );
        EcoZone regionZone = EcoZone.of(dominant) == localZone ? EcoZone.of(dominant) : localZone;
        String suffix = regionZone.name() + "_" + anchor[0] + "_" + anchor[1];
        return new MacroRegion(
                "REG_" + suffix,
                regionZone,
                anchor[0],
                anchor[1],
                anchorCenter[0],
                anchorCenter[1],
                dominant,
                "CUL_" + suffix
        );
    }

    private static int[] cellSeedCenter(long geoSeed, int gx, int gz) {
        long h = SeedUtils.mix64(geoSeed ^ (gx * 0x9E3779B97F4A7C15L) ^ (gz * 0xBF58476D1CE4E5B9L));
        double jx = 0.18 + ChunkFieldSampler.unit01(h) * 0.64;
        double jz = 0.18 + ChunkFieldSampler.unit01(SeedUtils.mix64(h ^ 0x55L)) * 0.64;
        int sx = (int) Math.floor((gx + jx) * MACRO_REGION_CELL_CHUNKS);
        int sz = (int) Math.floor((gz + jz) * MACRO_REGION_CELL_CHUNKS);
        return new int[]{sx, sz};
    }

    /** 仅允许同 EcoZone 的相邻单元合并为同一地区锚点，避免不同气候带混编 */
    private static int[] mergeSameZoneAnchor(
            long geoSeed,
            int gx,
            int gz,
            EcoZone targetZone,
            int prehistoryTick
    ) {
        int bestGx = gx;
        int bestGz = gz;
        long bestOrder = SeedUtils.mix64(
                geoSeed ^ (gx * 0x517CC1B727220A95L) ^ (gz * 0x94D049BB133111EBL)
        );
        int[] selfCenter = cellSeedCenter(geoSeed, gx, gz);

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = gx + dx;
                int nz = gz + dz;
                int[] nc = cellSeedCenter(geoSeed, nx, nz);
                BiomeBand nb = TerrainSimulator.sampleBiomeAtTick(geoSeed, nc[0], nc[1], prehistoryTick);
                if (EcoZone.of(nb) != targetZone) {
                    continue;
                }

                // 校验两中心中点是否仍属相容生态带，防止隔着沙漠把两片平原连在一起
                int midX = (selfCenter[0] + nc[0]) >> 1;
                int midZ = (selfCenter[1] + nc[1]) >> 1;
                BiomeBand midBiome = TerrainSimulator.sampleBiomeAtTick(geoSeed, midX, midZ, prehistoryTick);
                if (EcoZone.affinityCost(EcoZone.of(midBiome), targetZone) > 1.5) {
                    continue;
                }

                long order = SeedUtils.mix64(
                        geoSeed ^ (nx * 0x517CC1B727220A95L) ^ (nz * 0x94D049BB133111EBL)
                );
                if (order < bestOrder) {
                    bestOrder = order;
                    bestGx = nx;
                    bestGz = nz;
                }
            }
        }
        return new int[]{bestGx, bestGz};
    }

    private static BiomeEntry pickWeightedBiome(Random rand, List<BiomeEntry> biomes) {
        int totalWeight = 0;
        for (BiomeEntry entry : biomes) {
            totalWeight += entry.weight;
        }
        int roll = rand.nextInt(totalWeight);
        int cursor = 0;
        for (BiomeEntry entry : biomes) {
            cursor += entry.weight;
            if (roll < cursor) {
                return entry;
            }
        }
        return biomes.getLast();
    }

    private static int nextInRange(Random rand, int min, int max) {
        if (max <= min) {
            return min;
        }
        return min + rand.nextInt(max - min + 1);
    }

    private static List<String> pickUnique(Random rand, List<String> pool, int count) {
        if (pool.isEmpty() || count <= 0) {
            return List.of();
        }
        List<String> copy = new ArrayList<>(pool);
        Collections.shuffle(copy, rand);
        return copy.subList(0, Math.min(count, copy.size()));
    }
}
