package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ResourceCatalog {

    public record ResourceRule(
            String id,
            Map<String, Double> biomeWeights,
            int minElevMilli,
            int maxElevMilli
    ) {
        public ResourceRule {
            id = normalizeId(id);
            biomeWeights = biomeWeights == null ? Map.of() : Map.copyOf(biomeWeights);
        }

        public double weightFor(BiomeBand biome, int elevMilli) {
            if (biome == null || elevMilli < minElevMilli || elevMilli > maxElevMilli) {
                return 0.0;
            }
            Double w = biomeWeights.get(biome.name());
            return w != null && w > 0.0 ? w : 0.0;
        }
    }

    private final List<ResourceRule> rules;
    private final Map<String, Integer> bitIndexById;
    private final String fallbackId;

    public ResourceCatalog(List<ResourceRule> rawRules) {
        if (rawRules == null || rawRules.isEmpty()) {
            throw new IllegalArgumentException("Resource catalog must define at least one resource rule");
        }
        if (rawRules.size() > Long.SIZE) {
            throw new IllegalArgumentException("Resource catalog supports at most " + Long.SIZE + " kinds");
        }
        this.rules = List.copyOf(rawRules);
        Map<String, Integer> indexMap = new LinkedHashMap<>(rawRules.size() * 2);
        for (int i = 0; i < this.rules.size(); i++) {
            String id = this.rules.get(i).id();
            if (indexMap.putIfAbsent(id, i) != null) {
                throw new IllegalArgumentException("Duplicate resource kind id: " + id);
            }
        }
        this.bitIndexById = Map.copyOf(indexMap);
        this.fallbackId = this.rules.getFirst().id();
    }

    public static ResourceCatalog defaults() {
        return new ResourceCatalog(List.of(
                new ResourceRule("GRAIN", Map.of("PLAINS", 0.85, "FOREST", 0.18), -20, 1200),
                new ResourceRule("TIMBER", Map.of("FOREST", 0.82, "COAST", 0.20), -20, 1200),
                new ResourceRule("ORE", Map.of("MOUNTAINS", 0.78, "PLAINS", 0.15, "DESERT", 0.26, "ICE_CAVES", 0.28), -1000, 1200),
                new ResourceRule("SALT", Map.of("COAST", 0.80, "OCEAN", 0.80), -1000, 1200),
                new ResourceRule("SPICE", Map.of("DESERT", 0.74), -1000, 1200),
                new ResourceRule("CRYSTAL", Map.of("ICE_CAVES", 0.72, "MOUNTAINS", 0.22), -1000, 1200)
        ));
    }

    public String fallbackId() {
        return fallbackId;
    }

    public long bitOf(String resourceId) {
        Integer idx = bitIndexById.get(normalizeId(resourceId));
        return idx == null ? 0L : (1L << idx);
    }

    public String classifyAt(long geoSeed, BiomeBand biome, int chunkX, int chunkZ, int elevMilli) {
        double totalWeight = 0.0;
        for (ResourceRule rule : rules) {
            totalWeight += rule.weightFor(biome, elevMilli);
        }
        if (totalWeight <= 0.0) {
            return fallbackId;
        }
        long h = SeedUtils.mix64(
                geoSeed ^ (chunkX * 0x9E3779B97F4A7C15L) ^ (chunkZ * 0xBF58476D1CE4E5B9L) ^ 0x517CC1B727220A95L
        );
        double target = ((h >>> 11) * (1.0 / (1L << 53))) * totalWeight;
        double acc = 0.0;
        for (ResourceRule rule : rules) {
            double w = rule.weightFor(biome, elevMilli);
            if (w <= 0.0) {
                continue;
            }
            acc += w;
            if (target <= acc) {
                return rule.id();
            }
        }
        return fallbackId;
    }

    private static String normalizeId(String id) {
        return id == null ? "" : id.trim().toUpperCase(Locale.ROOT);
    }

    private static final Map<List<ResourceRule>, ResourceCatalog> CATALOG_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static ResourceCatalog fromRules(List<ResourceRule> rawRules) {
        if (rawRules == null || rawRules.isEmpty()) {
            throw new IllegalArgumentException("geography.gen.cfg.json must define non-empty resourceKinds");
        }
        List<ResourceRule> key = List.copyOf(rawRules);
        return CATALOG_CACHE.computeIfAbsent(key, ResourceCatalog::new);
    }
}
