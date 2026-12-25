package loi.doth.world.engine.generation;

import loi.doth.world.data.Settlement;
import loi.doth.world.data.Settlement.*;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class SettlementEvaluator {

    private static final double MARITIME_SPACING_MULTIPLIER = 2.2;
    private static final RawCandidate EMPTY = new RawCandidate(0, 0, null, -1, 0);

    private record RawCandidate(
            double chunkX,
            double chunkZ,
            BiomeBand biome,
            double priority,
            long seed
    ) {
    }

    private SettlementEvaluator() {}

    private static long cellKey(int cellX, int cellZ) {
        return (((long) cellX) << 32) | (cellZ & 0xFFFFFFFFL);
    }

    private static RawCandidate cachedCandidate(
            Map<Long, RawCandidate> memo,
            long worldSeed,
            BiomeSampler sampler,
            int cellX,
            int cellZ,
            SettlementFieldParams params
    ) {
        long key = cellKey(cellX, cellZ);
        RawCandidate cached = memo.get(key);
        if (cached != null) {
            return cached == EMPTY ? null : cached;
        }
        RawCandidate computed = candidateAtCell(worldSeed, sampler, cellX, cellZ, params);
        memo.put(key, computed == null ? EMPTY : computed);
        return computed;
    }

    /** 查询任意区块窗口内经过邻格优先级抑制的母聚落点 */
    public static List<SettlementPoint> querySettlementsInChunkBox(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            SettlementFieldParams params
    ) {
        int cellSize = Math.max(16, params.cellSizeChunks());
        int minCellX = Math.floorDiv(minChunkX, cellSize);
        int maxCellX = Math.floorDiv(maxChunkX, cellSize);
        int minCellZ = Math.floorDiv(minChunkZ, cellSize);
        int maxCellZ = Math.floorDiv(maxChunkZ, cellSize);

        Map<Long, RawCandidate> memo = new java.util.HashMap<>();
        List<SettlementPoint> result = new ArrayList<>();
        for (int cz = minCellZ; cz <= maxCellZ; cz++) {
            for (int cx = minCellX; cx <= maxCellX; cx++) {
                SettlementPoint point = resolveSettlementAtCell(memo, worldSeed, sampler, cx, cz, params);
                if (point != null
                        && point.chunkX() >= minChunkX && point.chunkX() <= maxChunkX
                        && point.chunkZ() >= minChunkZ && point.chunkZ() <= maxChunkZ) {
                    result.add(point);
                }
            }
        }
        return result;
    }

    private static SettlementPoint resolveSettlementAtCell(
            Map<Long, RawCandidate> memo,
            long worldSeed,
            BiomeSampler sampler,
            int cellX,
            int cellZ,
            SettlementFieldParams params
    ) {
        RawCandidate self = cachedCandidate(memo, worldSeed, sampler, cellX, cellZ, params);
        if (self == null) {
            return null;
        }

        boolean selfMaritime = isMaritimeBiome(self.biome());
        double maxCheckDist = selfMaritime
                ? params.minSpacingChunks() * MARITIME_SPACING_MULTIPLIER
                : params.minSpacingChunks();
        int cellSize = Math.max(16, params.cellSizeChunks());
        int span = (int) Math.ceil(maxCheckDist / cellSize);

        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                RawCandidate other = cachedCandidate(memo, worldSeed, sampler, cellX + dx, cellZ + dz, params);
                if (other == null) {
                    continue;
                }
                double requiredSpacing = (selfMaritime && isMaritimeBiome(other.biome()))
                        ? maxCheckDist
                        : params.minSpacingChunks();
                double d = Math.hypot(other.chunkX() - self.chunkX(), other.chunkZ() - self.chunkZ());
                if (d < requiredSpacing && higherPriority(other, self)) {
                    return null;
                }
            }
        }

        return getSettlementPoint(worldSeed, sampler, cellX, cellZ, self);
    }

    private static SettlementPoint getSettlementPoint(long worldSeed, BiomeSampler sampler, int cellX, int cellZ, RawCandidate self) {
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        int preTick = TerrainSimulator.activeParams().prehistoryTicks();
        int icx = (int) Math.floor(self.chunkX());
        int icz = (int) Math.floor(self.chunkZ());
        GeographyGenerator.MacroRegion region = GeographyGenerator.resolveMacroRegion(
                geoSeed, sampler, icx, icz, preTick
        );

        String suffix = cellX + "_" + cellZ;
        return new SettlementPoint(
                "ST_" + suffix,
                "polity_" + suffix,
                region.rootCultureId(),
                cellX,
                cellZ,
                self.chunkX(),
                self.chunkZ(),
                self.biome(),
                self.biome().preferredStyle(),
                self.seed()
        );
    }

    /** 迁出候选选址评分：资源高权重 + 己方轻排斥 / 非己方重排斥 */
    public static double[] pickWeightedOutpostSite(
            long worldSeed,
            BiomeSampler sampler,
            long seed,
            String selfPolityId,
            double originX,
            double originZ,
            List<SettlementPoint> knownAnchors,
            SettlementFieldParams params
    ) {
        double bestScore = -1.0;
        double[] bestPoint = null;

        for (int attempt = 0; attempt < 16; attempt++) {
            long s = SeedUtils.mix64(seed ^ (attempt * 0x9E3779B97F4A7C15L));
            double angle = ChunkFieldSampler.unit01(s) * Math.PI * 2.0;
            double dist = params.minOutpostDistance()
                    + ChunkFieldSampler.unit01(SeedUtils.mix64(s ^ 7L))
                    * (params.maxOutpostDistance() - params.minOutpostDistance());
            double cx = originX + Math.cos(angle) * dist;
            double cz = originZ + Math.sin(angle) * dist;
            int icx = (int) Math.floor(cx);
            int icz = (int) Math.floor(cz);

            if (!ChunkFieldSampler.allowMaritimeSite(
                    sampler, s, icx, icz, 0, knownAnchors, params.minSpacingChunks()
            )) {
                continue;
            }
            BiomeBand biome = sampler.sampleChunk(icx, icz);

            double baseScore = ChunkFieldSampler.evaluateSiteScore(
                    worldSeed, biome, icx, icz, params.resourceWeight()
            );
            double presenceFactor = 1.0;
            for (SettlementPoint other : knownAnchors) {
                double d = Math.hypot(other.chunkX() - cx, other.chunkZ() - cz);
                if (d >= params.territoryCheckRadius()) {
                    continue;
                }
                double prox = 1.0 - (d / params.territoryCheckRadius());
                double penalty = selfPolityId.equals(other.polityId())
                        ? params.ownTerritoryPenalty()
                        : params.foreignTerritoryPenalty();
                presenceFactor *= Math.max(0.05, 1.0 - penalty * prox);
            }

            double distFactor = 1.0 / (1.0 + dist / Math.max(1.0, params.maxOutpostDistance()));
            double finalWeight = baseScore * presenceFactor * distFactor;
            if (finalWeight > bestScore) {
                bestScore = finalWeight;
                bestPoint = new double[]{cx, cz};
            }
        }
        return bestScore >= 0.08 ? bestPoint : null;
    }

    /** 迁出推拉概率评分：母聚落发展/外压推力 + 目标资源增益拉力 */
    public static double computeMigrationProbability(
            long worldSeed,
            String selfPolityId,
            double originX,
            double originZ,
            BiomeBand originBiome,
            double targetX,
            double targetZ,
            BiomeBand targetBiome,
            int era,
            int foundedEra,
            int peakEra,
            List<SettlementPoint> knownAnchors,
            SettlementFieldParams params
    ) {
        int span = Math.max(1, peakEra - foundedEra);
        double maturity = Math.clamp((era - foundedEra) / (double) span, 0.0, 1.0);

        double foreignPressure = 0.0;
        for (SettlementPoint other : knownAnchors) {
            if (selfPolityId.equals(other.polityId())) {
                continue;
            }
            double d = Math.hypot(other.chunkX() - originX, other.chunkZ() - originZ);
            if (d < params.territoryCheckRadius()) {
                double prox = 1.0 - (d / params.territoryCheckRadius());
                foreignPressure = Math.max(foreignPressure, prox);
            }
        }
        double push = Math.clamp(maturity * 0.55 + foreignPressure * 0.45, 0.0, 1.0);

        double originRes = ChunkFieldSampler.sampleResourceRichness(
                worldSeed, originBiome, (int) Math.floor(originX), (int) Math.floor(originZ)
        );
        double targetRes = ChunkFieldSampler.sampleResourceRichness(
                worldSeed, targetBiome, (int) Math.floor(targetX), (int) Math.floor(targetZ)
        );
        double resourceGain = targetRes - originRes;
        double pull = Math.clamp(0.5 + resourceGain * params.resourceWeight() * 1.4, 0.0, 1.0);

        return Math.clamp(0.06 + push * 0.44 + pull * 0.42, 0.02, 0.92);
    }

    private static SettlementPoint resolveSettlementAtCell(
            long worldSeed,
            BiomeSampler sampler,
            int cellX,
            int cellZ,
            SettlementFieldParams params
    ) {
        RawCandidate self = candidateAtCell(worldSeed, sampler, cellX, cellZ, params);
        if (self == null) {
            return null;
        }

        boolean selfMaritime = isMaritimeBiome(self.biome());
        double maxCheckDist = selfMaritime
                ? params.minSpacingChunks() * MARITIME_SPACING_MULTIPLIER
                : params.minSpacingChunks();
        int cellSize = Math.max(16, params.cellSizeChunks());
        int span = (int) Math.ceil(maxCheckDist / cellSize);

        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                RawCandidate other = candidateAtCell(worldSeed, sampler, cellX + dx, cellZ + dz, params);
                if (other == null) {
                    continue;
                }
                double requiredSpacing = (selfMaritime && isMaritimeBiome(other.biome()))
                        ? maxCheckDist
                        : params.minSpacingChunks();
                double d = Math.hypot(other.chunkX() - self.chunkX(), other.chunkZ() - self.chunkZ());
                if (d < requiredSpacing && higherPriority(other, self)) {
                    return null;
                }
            }
        }

        return getSettlementPoint(worldSeed, sampler, cellX, cellZ, self);
    }

    private static RawCandidate candidateAtCell(
            long worldSeed,
            BiomeSampler sampler,
            int cellX,
            int cellZ,
            SettlementFieldParams params
    ) {
        long cellSeed = SeedUtils.mix64(
                worldSeed ^ (cellX * 0x9E3779B97F4A7C15L) ^ (cellZ * 0xBF58476D1CE4E5B9L) ^ 0x71D67FFFEDA60000L
        );
        if (ChunkFieldSampler.unit01(SeedUtils.mix64(cellSeed ^ 0x101L)) > params.spawnChance()) {
            return null;
        }

        int cellSize = Math.max(16, params.cellSizeChunks());
        double margin = 0.15;
        double range = 1.0 - margin * 2.0;
        double cx = cellX * (double) cellSize
                + (margin + ChunkFieldSampler.unit01(SeedUtils.mix64(cellSeed ^ 0x202L)) * range) * cellSize;
        double cz = cellZ * (double) cellSize
                + (margin + ChunkFieldSampler.unit01(SeedUtils.mix64(cellSeed ^ 0x303L)) * range) * cellSize;
        int icx = (int) Math.floor(cx);
        int icz = (int) Math.floor(cz);

        if (!ChunkFieldSampler.allowMaritimeSite(
                sampler, cellSeed, icx, icz, 0, List.of(), params.minSpacingChunks()
        )) {
            return null;
        }
        BiomeBand biome = sampler.sampleChunk(icx, icz);
        if (biome.baseSuitability() < params.minSuitability()) {
            return null;
        }

        double siteScore = ChunkFieldSampler.evaluateSiteScore(
                worldSeed, biome, icx, icz, params.resourceWeight()
        );
        double priority = siteScore * 0.65 + ChunkFieldSampler.unit01(SeedUtils.mix64(cellSeed ^ 0x404L)) * 0.35;
        return new RawCandidate(cx, cz, biome, priority, cellSeed);
    }

    private static boolean isMaritimeBiome(BiomeBand biome) {
        return biome == BiomeBand.COAST || biome == BiomeBand.OCEAN;
    }

    private static boolean higherPriority(RawCandidate a, RawCandidate b) {
        int cmp = Double.compare(a.priority(), b.priority());
        return cmp != 0 ? cmp > 0 : a.seed() > b.seed();
    }
}
