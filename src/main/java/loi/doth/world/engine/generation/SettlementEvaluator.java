package loi.doth.world.engine.generation;

import loi.doth.config.ConfigManager;
import loi.doth.config.WorldScaleConstants;
import loi.doth.config.SettlementConfig;
import loi.doth.world.data.Civilization.SettlementSite;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.BiomeBand;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SettlementEvaluator {

    public static final int AREA_CHUNKS = WorldScaleConstants.AREA_CHUNKS;   // 64
    public static final int LOCAL_CHUNKS = WorldScaleConstants.LOCAL_CHUNKS; // 1024
    public static final int MAX_PRE_SETTLEMENTS_PER_AREA = 4;
    public static final int MAX_SETTLEMENTS_PER_LOCAL = 64;
    public static final int SAMPLE_CENTER_STEP_CHUNKS = 2;
    public static final int CORRECTION_RADIUS_CHUNKS = 2 * AREA_CHUNKS;    // B 更正范围：周围 2 Area

    /** 水深阈值（千分之一归一化高程）与海旅部落规则 */
    public static final int DEEP_OCEAN_MAX_ELEV_MILLI = -50;
    public static final int SHALLOW_SEA_MAX_ELEV_MILLI = 0;
    public static final double LAND_BASE_SPAWN_CHANCE = 0.22;
    public static final double MARITIME_SPAWN_CHANCE = LAND_BASE_SPAWN_CHANCE / 3.0;
    public static final double MIN_LAND_SITE_SCORE = 0.52;
    public static final double MARITIME_EXCLUSION_MULTIPLIER = 3.0;
    public static final double MIN_BASE_EXCLUSION_CHUNKS = WorldScaleConstants.AREA_CHUNKS * 2.5; // 160 chunks

    @FunctionalInterface
    public interface AreaSiteScorer {
        double scoreAreaCenteredAt(int baseChunkX, int baseChunkZ);
    }

    private static volatile SettlementConfig cachedConfig;

    private SettlementEvaluator() {
    }

    public static SettlementConfig config() {
        SettlementConfig cfg = cachedConfig;
        if (cfg == null) {
            synchronized (SettlementEvaluator.class) {
                cfg = cachedConfig;
                if (cfg == null) {
                    cfg = ConfigManager.loadStrict(SettlementConfig.SPEC);
                    cachedConfig = cfg;
                }
            }
        }
        return cfg;
    }

    public static void reloadConfig() {
        synchronized (SettlementEvaluator.class) {
            cachedConfig = ConfigManager.loadStrict(SettlementConfig.SPEC);
        }
    }

    /**
     * 开局唯一一轮选址（内部固定 A 预选 + B 更正两次阶段），不涉及任何文明演化。
     */
    public static List<SettlementSite> selectInitialSites(
            long worldSeed,
            long geoSeed,
            int minAreaX,
            int minAreaZ,
            int maxAreaX,
            int maxAreaZ
    ) {
        SettlementConfig cfg = config();
        int padAreas = 3;
        List<int[]> neededAreas = new ArrayList<>();
        for (int az = minAreaZ - padAreas; az <= maxAreaZ + padAreas; az++) {
            for (int ax = minAreaX - padAreas; ax <= maxAreaX + padAreas; ax++) {
                neededAreas.add(new int[]{ax, az});
            }
        }
        List<AreaField> fields = TerrainSimulator.computeAreasParallel(geoSeed, neededAreas, 0);
        TerrainWindowIndex index = TerrainWindowIndex.build(fields, cfg);
        return selectInitialSites(
                worldSeed,
                minAreaX,
                minAreaZ,
                maxAreaX,
                maxAreaZ,
                index::scoreAreaCenteredAt,
                index,
                cfg
        );
    }

    public static List<SettlementSite> selectInitialSites(
            long worldSeed,
            int minAreaX,
            int minAreaZ,
            int maxAreaX,
            int maxAreaZ,
            AreaSiteScorer scorer,
            TerrainWindowIndex terrainIndex,
            SettlementConfig cfg
    ) {
        List<int[]> areaCoords = new ArrayList<>(
                (maxAreaX - minAreaX + 1) * (maxAreaZ - minAreaZ + 1)
        );
        for (int az = minAreaZ; az <= maxAreaZ; az++) {
            for (int ax = minAreaX; ax <= maxAreaX; ax++) {
                areaCoords.add(new int[]{ax, az});
            }
        }

        // 阶段 A：Area 内预选（深海 < -50 拒绝；浅海 [-50, 0) 以 1/3 陆地概率生成海旅部落；曼哈顿散列 <= 4）
        List<SettlementSite> preSelected = areaCoords.parallelStream()
                .flatMap(c -> phaseAPreselect(
                        worldSeed, c[0], c[1], scorer, terrainIndex, cfg
                ).stream())
                .toList();

        // 阶段 B：对预选点做一次周围 2 Area 更正寻优，并执行排斥检测（海旅部落扩大 3 倍）与 Local <= 64 截断
        List<SettlementSite> corrected = preSelected.parallelStream()
                .map(pre -> phaseBCorrect(worldSeed, pre, scorer, terrainIndex))
                .sorted(Comparator
                        .comparingDouble(SettlementSite::score).reversed()
                        .thenComparing(Comparator.comparingLong(SettlementSite::tieSeed).reversed()))
                .toList();

        return getAccepted(cfg, corrected);
    }

    private static @NonNull List<SettlementSite> getAccepted(SettlementConfig cfg, List<SettlementSite> corrected) {
        double baseSpacing = Math.max(MIN_BASE_EXCLUSION_CHUNKS, cfg.minManhattanChunks * 4.0);
        List<SettlementSite> accepted = new ArrayList<>();
        Map<Long, Integer> countByLocal = new HashMap<>();

        for (SettlementSite cand : corrected) {
            int localX = Math.floorDiv(cand.baseChunkX(), LOCAL_CHUNKS);
            int localZ = Math.floorDiv(cand.baseChunkZ(), LOCAL_CHUNKS);
            long localKey = packKey(localX, localZ);
            int localCount = countByLocal.getOrDefault(localKey, 0);
            if (localCount >= MAX_SETTLEMENTS_PER_LOCAL) {
                continue;
            }

            boolean blocked = false;
            for (SettlementSite existing : accepted) {
                if (cand.overlapsCenter(existing)) {
                    blocked = true;
                    break;
                }
                boolean involvesMaritime = cand.maritimeTribe() || existing.maritimeTribe();
                double requiredDist = involvesMaritime
                        ? baseSpacing * MARITIME_EXCLUSION_MULTIPLIER
                        : baseSpacing;
                double dx = cand.centerX() - existing.centerX();
                double dz = cand.centerZ() - existing.centerZ();
                if (dx * dx + dz * dz < requiredDist * requiredDist) {
                    blocked = true;
                    break;
                }
            }
            if (blocked) {
                continue;
            }

            accepted.add(cand);
            countByLocal.put(localKey, localCount + 1);
        }
        return accepted;
    }

    /** A：预选 */
    private static List<SettlementSite> phaseAPreselect(
            long worldSeed,
            int areaX,
            int areaZ,
            AreaSiteScorer scorer,
            TerrainWindowIndex terrainIndex,
            SettlementConfig cfg
    ) {
        int startX = areaX * AREA_CHUNKS;
        int startZ = areaZ * AREA_CHUNKS;
        List<SettlementSite> candidates = new ArrayList<>(32 * 32);

        for (int dz = 0; dz < AREA_CHUNKS; dz += SAMPLE_CENTER_STEP_CHUNKS) {
            int bz = startZ + dz;
            for (int dx = 0; dx < AREA_CHUNKS; dx += SAMPLE_CENTER_STEP_CHUNKS) {
                int bx = startX + dx;
                long hash = mix64(
                        worldSeed
                                ^ (bx * 0x9E3779B97F4A7C15L)
                                ^ (bz * 0xBF58476D1CE4E5B9L)
                                ^ 0x517CC1B727220A95L
                );
                SettlementSite evaluated = evaluateCandidateAt(bx, bz, hash, true, scorer, terrainIndex, cfg);
                if (evaluated != null) {
                    candidates.add(evaluated);
                }
            }
        }

        candidates.sort(Comparator
                .comparingDouble(SettlementSite::score).reversed()
                .thenComparing(Comparator.comparingLong(SettlementSite::tieSeed).reversed()));

        int minManhattan = cfg.minManhattanChunks;
        List<SettlementSite> picked = new ArrayList<>(MAX_PRE_SETTLEMENTS_PER_AREA);
        for (SettlementSite cand : candidates) {
            if (picked.size() >= MAX_PRE_SETTLEMENTS_PER_AREA) {
                break;
            }
            boolean farEnough = true;
            for (SettlementSite prev : picked) {
                double factor = (cand.maritimeTribe() || prev.maritimeTribe())
                        ? MARITIME_EXCLUSION_MULTIPLIER
                        : 1.0;
                int manhattan = Math.abs(cand.baseChunkX() - prev.baseChunkX())
                        + Math.abs(cand.baseChunkZ() - prev.baseChunkZ());
                if (manhattan < minManhattan * factor) {
                    farEnough = false;
                    break;
                }
            }
            if (farEnough) {
                picked.add(cand);
            }
        }
        return picked;
    }

    /** B：更正（在周围 2 Area 内寻找更优点，若无更优点则保留原预选中心） */
    private static SettlementSite phaseBCorrect(
            long worldSeed,
            SettlementSite origin,
            AreaSiteScorer scorer,
            TerrainWindowIndex terrainIndex
    ) {
        double originScore = scorer.scoreAreaCenteredAt(origin.baseChunkX(), origin.baseChunkZ());
        SettlementSite best = new SettlementSite(
                origin.baseChunkX(),
                origin.baseChunkZ(),
                originScore,
                origin.resourceMask(),
                origin.centerBiome(),
                origin.centerElevMilli(),
                origin.tieSeed(),
                origin.maritimeTribe()
        );

        for (int dz = -CORRECTION_RADIUS_CHUNKS; dz <= CORRECTION_RADIUS_CHUNKS; dz += SAMPLE_CENTER_STEP_CHUNKS) {
            int bz = origin.baseChunkZ() + dz;
            for (int dx = -CORRECTION_RADIUS_CHUNKS; dx <= CORRECTION_RADIUS_CHUNKS; dx += SAMPLE_CENTER_STEP_CHUNKS) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int bx = origin.baseChunkX() + dx;
                long hash = mix64(
                        worldSeed ^ (bx * 0x9E3779B97F4A7C15L) ^ (bz * 0xBF58476D1CE4E5B9L)
                );
                SettlementSite cand = evaluateCandidateAt(bx, bz, hash, false, scorer, terrainIndex, config());
                if (cand != null && cand.score() > best.score()) {
                    best = cand;
                }
            }
        }
        return best;
    }

    private static SettlementSite evaluateCandidateAt(
            int bx,
            int bz,
            long hash,
            boolean withJitter,
            AreaSiteScorer scorer,
            TerrainWindowIndex terrainIndex,
            SettlementConfig cfg
    ) {
        int centerElev = terrainIndex.sampleElevMilli(bx + 1, bz + 1);
        if (centerElev < DEEP_OCEAN_MAX_ELEV_MILLI) {
            return null;
        }

        double spawnRoll = unit01(mix64(hash ^ 0x4D41524954494D45L));
        boolean isShallowSea = centerElev < SHALLOW_SEA_MAX_ELEV_MILLI;
        double requiredChance = isShallowSea ? MARITIME_SPAWN_CHANCE : LAND_BASE_SPAWN_CHANCE;
        if (spawnRoll >= requiredChance) {
            return null;
        }

        double score = scorer.scoreAreaCenteredAt(bx, bz);
        if (score < MIN_LAND_SITE_SCORE) {
            return null;
        }
        if (withJitter) {
            score += unit01(hash) * cfg.roundOneJitter;
        }
        long mask = terrainIndex.sampleCenterResourceMask(bx, bz);
        BiomeBand biome = terrainIndex.sampleBiome(bx + 1, bz + 1);
        return new SettlementSite(bx, bz, score, mask, biome, centerElev, hash, isShallowSea);
    }

    private static double[] compileBiomeSuitabilityLut(SettlementConfig cfg) {
        BiomeBand[] bands = BiomeBand.values();
        double[] lut = new double[bands.length];
        Map<String, Double> normalized = new HashMap<>(cfg.biomeSuitability.size() * 2);
        for (Map.Entry<String, Double> e : cfg.biomeSuitability.entrySet()) {
            normalized.put(e.getKey().trim().toUpperCase(Locale.ROOT), e.getValue());
        }
        for (int i = 0; i < bands.length; i++) {
            lut[i] = normalized.getOrDefault(bands[i].name(), 0.0);
        }
        return lut;
    }

    private static long packKey(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit01(long hash) {
        return (hash >>> 11) * (1.0 / (1L << 53));
    }

    public static final class TerrainWindowIndex {
        private static final int SAT_STRIDE = AREA_CHUNKS + 1;

        private record AreaSat(AreaField field, double[] scorePrefix) {
            double rectSum(int x0, int z0, int x1, int z1) {
                if (x0 >= x1 || z0 >= z1) {
                    return 0.0;
                }
                int r1 = z1 * SAT_STRIDE;
                int r0 = z0 * SAT_STRIDE;
                return scorePrefix[r1 + x1]
                        - scorePrefix[r0 + x1]
                        - scorePrefix[r1 + x0]
                        + scorePrefix[r0 + x0];
            }
        }

        private final Map<Long, AreaSat> areas;
        private final SettlementConfig cfg;

        private TerrainWindowIndex(Map<Long, AreaSat> areas, SettlementConfig cfg) {
            this.areas = areas;
            this.cfg = cfg;
        }

        public static TerrainWindowIndex build(List<AreaField> fields, SettlementConfig cfg) {
            Map<Long, AreaField> rawByKey = new HashMap<>(fields.size() * 2);
            for (AreaField field : fields) {
                rawByKey.put(packKey(field.areaX(), field.areaZ()), field);
            }

            double[] biomeLut = compileBiomeSuitabilityLut(cfg);
            double wSum = cfg.biomeWeight + cfg.richnessWeight;
            double wBiome = cfg.biomeWeight / wSum;
            double wRichness = cfg.richnessWeight / wSum;
            int idealMax = cfg.idealMaxElevMilli;
            double falloffSpan = cfg.highElevFalloffSpan;
            double minHighFactor = cfg.minHighElevFactor;
            double slopeScale = cfg.slopePenaltyScale;
            double maxSlopePenalty = cfg.maxSlopePenalty;

            Map<Long, AreaSat> map = new ConcurrentHashMap<>(fields.size() * 2);
            fields.parallelStream().forEach(field -> {
                double[] sat = new double[SAT_STRIDE * SAT_STRIDE];
                int originX = field.areaX() * AREA_CHUNKS;
                int originZ = field.areaZ() * AREA_CHUNKS;

                for (int lz = 0; lz < AREA_CHUNKS; lz++) {
                    double rowAcc = 0.0;
                    int prevRow = lz * SAT_STRIDE;
                    int curRow = (lz + 1) * SAT_STRIDE;
                    int wz = originZ + lz;
                    for (int lx = 0; lx < AREA_CHUNKS; lx++) {
                        int wx = originX + lx;
                        int idx = field.index(lx, lz);
                        int biomeOrd = field.biomeOrdinals()[idx] & 0xFF;
                        double suit = biomeOrd < biomeLut.length ? biomeLut[biomeOrd] : 0.0;
                        int elev = field.elevMilli()[idx];

                        double elevFactor;
                        if (elev < DEEP_OCEAN_MAX_ELEV_MILLI) {
                            elevFactor = 0.0;
                        } else if (elev < SHALLOW_SEA_MAX_ELEV_MILLI) {
                            suit = Math.max(suit, 0.45);
                            elevFactor = 0.65;
                        } else if (elev <= idealMax) {
                            elevFactor = 1.0;
                        } else {
                            elevFactor = Math.max(
                                    minHighFactor,
                                    1.0 - (elev - idealMax) / falloffSpan
                            );
                        }

                        double cellScore = 0.0;
                        if (elevFactor > 0.0) {
                            int hxPos = lookupElev(rawByKey, wx + 1, wz, elev);
                            int hxNeg = lookupElev(rawByKey, wx - 1, wz, elev);
                            int hzPos = lookupElev(rawByKey, wx, wz + 1, elev);
                            int hzNeg = lookupElev(rawByKey, wx, wz - 1, elev);
                            double slope = Math.hypot((hxPos - hxNeg) * 0.5, (hzPos - hzNeg) * 0.5);
                            double slopePenalty = Math.clamp(slope / slopeScale, 0.0, maxSlopePenalty);
                            double richness = field.resourceRichness()[idx];
                            cellScore = (suit * wBiome + richness * wRichness)
                                    * elevFactor
                                    * (1.0 - slopePenalty);
                        }

                        rowAcc += cellScore;
                        sat[curRow + lx + 1] = sat[prevRow + lx + 1] + rowAcc;
                    }
                }
                map.put(packKey(field.areaX(), field.areaZ()), new AreaSat(field, sat));
            });
            return new TerrainWindowIndex(map, cfg);
        }

        private static int lookupElev(Map<Long, AreaField> rawByKey, int wx, int wz, int fallback) {
            int ax = Math.floorDiv(wx, AREA_CHUNKS);
            int az = Math.floorDiv(wz, AREA_CHUNKS);
            AreaField f = rawByKey.get(packKey(ax, az));
            if (f == null) {
                return fallback;
            }
            int lx = Math.floorMod(wx, AREA_CHUNKS);
            int lz = Math.floorMod(wz, AREA_CHUNKS);
            return f.elevMilli()[f.index(lx, lz)];
        }

        public double scoreAreaCenteredAt(int baseChunkX, int baseChunkZ) {
            int centerElev = sampleElevMilli(baseChunkX + 1, baseChunkZ + 1);
            if (centerElev < DEEP_OCEAN_MAX_ELEV_MILLI) {
                return 0.0;
            }

            int minX = baseChunkX - 31;
            int minZ = baseChunkZ - 31;
            int maxX = minX + AREA_CHUNKS;
            int maxZ = minZ + AREA_CHUNKS;

            int minAx = Math.floorDiv(minX, AREA_CHUNKS);
            int maxAx = Math.floorDiv(maxX - 1, AREA_CHUNKS);
            int minAz = Math.floorDiv(minZ, AREA_CHUNKS);
            int maxAz = Math.floorDiv(maxZ - 1, AREA_CHUNKS);

            double sum = 0.0;
            for (int az = minAz; az <= maxAz; az++) {
                int areaOriginZ = az * AREA_CHUNKS;
                int z0 = Math.max(0, minZ - areaOriginZ);
                int z1 = Math.min(AREA_CHUNKS, maxZ - areaOriginZ);
                for (int ax = minAx; ax <= maxAx; ax++) {
                    AreaSat entry = areas.get(packKey(ax, az));
                    if (entry == null) {
                        continue;
                    }
                    int areaOriginX = ax * AREA_CHUNKS;
                    int x0 = Math.max(0, minX - areaOriginX);
                    int x1 = Math.min(AREA_CHUNKS, maxX - areaOriginX);
                    sum += entry.rectSum(x0, z0, x1, z1);
                }
            }

            double avgScore = sum / (AREA_CHUNKS * (double) AREA_CHUNKS);
            long resourceMask = sampleCenterResourceMask(baseChunkX, baseChunkZ);
            int kindCount = Long.bitCount(resourceMask);
            double diversityNorm = Math.min(1.0, kindCount / (double) cfg.diversityFullKinds);
            return avgScore * (1.0 + cfg.diversityBonusWeight * diversityNorm);
        }

        public long sampleCenterResourceMask(int baseChunkX, int baseChunkZ) {
            long mask = 0L;
            for (int dz = 0; dz < 2; dz++) {
                for (int dx = 0; dx < 2; dx++) {
                    int wx = baseChunkX + dx;
                    int wz = baseChunkZ + dz;
                    AreaSat entry = areaOfChunk(wx, wz);
                    if (entry != null) {
                        int lx = Math.floorMod(wx, AREA_CHUNKS);
                        int lz = Math.floorMod(wz, AREA_CHUNKS);
                        mask |= entry.field().resourceMasks()[entry.field().index(lx, lz)];
                    }
                }
            }
            return mask;
        }

        public BiomeBand sampleBiome(int chunkX, int chunkZ) {
            AreaSat entry = areaOfChunk(chunkX, chunkZ);
            if (entry == null) {
                return BiomeBand.OCEAN;
            }
            int lx = Math.floorMod(chunkX, AREA_CHUNKS);
            int lz = Math.floorMod(chunkZ, AREA_CHUNKS);
            int ord = entry.field().biomeOrdinals()[entry.field().index(lx, lz)] & 0xFF;
            BiomeBand[] bands = BiomeBand.values();
            return ord < bands.length ? bands[ord] : BiomeBand.OCEAN;
        }

        public int sampleElevMilli(int chunkX, int chunkZ) {
            AreaSat entry = areaOfChunk(chunkX, chunkZ);
            if (entry == null) {
                return -500;
            }
            int lx = Math.floorMod(chunkX, AREA_CHUNKS);
            int lz = Math.floorMod(chunkZ, AREA_CHUNKS);
            return entry.field().elevMilli()[entry.field().index(lx, lz)];
        }

        private AreaSat areaOfChunk(int chunkX, int chunkZ) {
            int ax = Math.floorDiv(chunkX, AREA_CHUNKS);
            int az = Math.floorDiv(chunkZ, AREA_CHUNKS);
            return areas.get(packKey(ax, az));
        }
    }
}
