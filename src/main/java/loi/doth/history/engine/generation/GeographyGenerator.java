package loi.doth.history.engine.generation;

import loi.doth.history.engine.generation.config.GeographyGenConfig;
import loi.doth.history.engine.generation.config.GeographyGenConfig.BiomeEntry;
import loi.doth.history.model.data.Geography;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class GeographyGenerator {
    public static List<Geography> generateGeography(long seed) {
        GeographyGenConfig config = GeographyGenConfig.loadStrict();
        return generateGeography(seed, config);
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
