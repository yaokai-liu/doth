package loi.doth.world.engine.generation;

import loi.doth.config.ConfigManager;
import loi.doth.config.ResourceConfig;
import loi.doth.config.TerrainConfig;
import loi.doth.config.WorldScaleConstants;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.AreaKey;
import loi.doth.world.data.Terrain.BiomeBand;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class TerrainSimulator {

    public static final int AREA_SIZE = WorldScaleConstants.AREA_CHUNKS; // 64
    public static final int AREA_CELL_COUNT = AREA_SIZE * AREA_SIZE;     // 4096
    public static final double YEARS_PER_CREATION_TICK = 100_000.0;
    public static final double YEARS_PER_CIV_STEP = 10.0;
    public static final double CREATION_TICKS_PER_CIV_STEP =
            YEARS_PER_CIV_STEP / YEARS_PER_CREATION_TICK; // 1e-4

    /** GPU 友好的扁平板块描述（x, z, vx, vz, baseElev, isContinental） */
    public static final int PLATE_STRIDE = 6;

    private static final double BASE_PLATE_CHUNKS = WorldScaleConstants.LANDY_CHUNKS;     // 1 landy
    private static final double BASE_BOUNDARY_CHUNKS = WorldScaleConstants.REGION_CHUNKS; // 1 region
    private static final double BASE_DRIFT_LANDY_FRACTION = 0.10;
    private static final double BASE_WARP_CELL_RATIO = 0.42;
    private static final double BASE_WARP_AMP_RATIO = 1.45;
    private static final double BASE_COAST_BLEND_RATIO = 1.35;
    private static final double BASE_RELIEF_WAVELENGTH_CHUNKS = 2200.0;

    /** 由归一化 TerrainConfig 编译并缓存的运行时参数快照 */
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

    /** 可替换为 GPU Compute Shader 后端的 Area 批量计算接口 */
    @FunctionalInterface
    public interface AreaComputeBackend {
        AreaField computeArea(
                long geoSeed,
                int areaX,
                int areaZ,
                double geoTime,
                CompiledTerrainParams params,
                CompiledResourceRule[] rules
        );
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

    private static volatile TerrainConfig cachedTerrainConfig;
    private static volatile CompiledTerrainParams cachedTerrainParams;
    private static volatile CompiledResourceRule[] cachedResourceRules;
    private static volatile AreaComputeBackend backend = TerrainSimulator::computeAreaCpu;
    private static final ConcurrentHashMap<AreaKey, AreaField> AREA_CACHE = new ConcurrentHashMap<>();

    private TerrainSimulator() {
    }

    public static TerrainConfig terrainConfig() {
        TerrainConfig cfg = cachedTerrainConfig;
        if (cfg == null) {
            synchronized (TerrainSimulator.class) {
                cfg = cachedTerrainConfig;
                if (cfg == null) {
                    cfg = ConfigManager.loadStrict(TerrainConfig.SPEC);
                    cachedTerrainConfig = cfg;
                    cachedTerrainParams = compileTerrainParams(cfg);
                }
            }
        }
        return cfg;
    }

    public static CompiledTerrainParams terrainParams() {
        CompiledTerrainParams p = cachedTerrainParams;
        if (p == null) {
            synchronized (TerrainSimulator.class) {
                p = cachedTerrainParams;
                if (p == null) {
                    TerrainConfig cfg = ConfigManager.loadStrict(TerrainConfig.SPEC);
                    cachedTerrainConfig = cfg;
                    p = compileTerrainParams(cfg);
                    cachedTerrainParams = p;
                }
            }
        }
        return p;
    }

    public static CompiledResourceRule[] resourceRules() {
        CompiledResourceRule[] rules = cachedResourceRules;
        if (rules == null) {
            synchronized (TerrainSimulator.class) {
                rules = cachedResourceRules;
                if (rules == null) {
                    ResourceConfig resCfg = ConfigManager.loadStrict(ResourceConfig.SPEC);
                    rules = compileResources(resCfg);
                    cachedResourceRules = rules;
                }
            }
        }
        return rules;
    }

    public static void reloadConfigs() {
        synchronized (TerrainSimulator.class) {
            TerrainConfig tCfg = ConfigManager.loadStrict(TerrainConfig.SPEC);
            cachedTerrainConfig = tCfg;
            cachedTerrainParams = compileTerrainParams(tCfg);
            cachedResourceRules = compileResources(ConfigManager.loadStrict(ResourceConfig.SPEC));
            AREA_CACHE.clear();
        }
    }

    public static void setBackend(AreaComputeBackend customBackend) {
        if (customBackend != null) {
            backend = customBackend;
            AREA_CACHE.clear();
        }
    }

    public static void clearCache() {
        AREA_CACHE.clear();
    }

    public static String resourceIdOf(short ruleIndex) {
        CompiledResourceRule[] rules = resourceRules();
        if (ruleIndex < 0 || ruleIndex >= rules.length) {
            return "";
        }
        return rules[ruleIndex].id();
    }

    private static CompiledTerrainParams compileTerrainParams(TerrainConfig cfg) {
        int ticks = cfg.creationTicks;
        int plateCell = Math.max(128, (int) Math.round(BASE_PLATE_CHUNKS * cfg.plateScale));
        double driftSpeed = (BASE_DRIFT_LANDY_FRACTION * BASE_PLATE_CHUNKS * cfg.plateDriftScale)
                / Math.max(1, ticks);
        double boundaryWidth = Math.max(16.0, BASE_BOUNDARY_CHUNKS * cfg.boundaryWidthScale);
        double warpFreq = 1.0 / Math.max(64.0, plateCell * BASE_WARP_CELL_RATIO * cfg.boundaryWarpScale);
        double warpAmp = boundaryWidth * BASE_WARP_AMP_RATIO * cfg.boundaryWarpStrength;
        double coastBlend = Math.max(24.0, boundaryWidth * BASE_COAST_BLEND_RATIO * cfg.coastBlendScale);
        double reliefBaseFreq = 1.0 / Math.max(64.0, BASE_RELIEF_WAVELENGTH_CHUNKS * cfg.reliefScale);

        return new CompiledTerrainParams(
                ticks,
                plateCell,
                cfg.plateJitter,
                driftSpeed,
                cfg.oceanicBaseElev,
                cfg.continentalBaseElev,
                cfg.continentalRatio,
                cfg.convergenceUplift,
                cfg.divergenceRift,
                cfg.transformShearRidge,
                boundaryWidth,
                cfg.erosionRatePerTick,
                cfg.seaLevelElev,
                warpFreq,
                warpAmp,
                warpFreq * cfg.boundaryWarpDetailFreq,
                warpAmp * cfg.boundaryWarpDetailRatio,
                coastBlend,
                Math.max(24.0, coastBlend * 0.65),
                reliefBaseFreq,
                reliefBaseFreq * cfg.reliefDetailFreq,
                cfg.continentalReliefAmp,
                cfg.continentalBandReliefAmp,
                cfg.oceanicReliefAmp,
                cfg.oceanicBandReliefAmp
        );
    }

    /** 多线程并行生成一批 Area（适用于创世预热或窗口加载） */
    public static List<AreaField> computeAreasParallel(
            long geoSeed,
            List<int[]> areaCoords,
            int civStep
    ) {
        CompiledTerrainParams p = terrainParams();
        CompiledResourceRule[] rules = resourceRules();
        double geoTime = p.creationTicks() + Math.max(0, civStep) * CREATION_TICKS_PER_CIV_STEP;
        return areaCoords.parallelStream()
                .map(c -> getOrComputeArea(geoSeed, c[0], c[1], geoTime, p, rules))
                .toList();
    }

    public static AreaField getOrComputeArea(
            long geoSeed,
            int areaX,
            int areaZ,
            double geoTime
    ) {
        return getOrComputeArea(geoSeed, areaX, areaZ, geoTime, terrainParams(), resourceRules());
    }

    public static AreaField getOrComputeArea(
            long geoSeed,
            int areaX,
            int areaZ,
            double geoTime,
            CompiledTerrainParams p,
            CompiledResourceRule[] rules
    ) {
        long quantizedTime = Math.round(geoTime * 10_000.0); // 10 年一档 (1e-4)
        AreaKey key = new AreaKey(geoSeed, areaX, areaZ, quantizedTime);
        return AREA_CACHE.computeIfAbsent(
                key,
                k -> backend.computeArea(geoSeed, areaX, areaZ, geoTime, p, rules)
        );
    }

    /** 将指定 Area 周围 3x3 板块晶胞打包为连续 float[]，可直接上传 GPU SSBO */
    public static float[] packPlatesForGpu(
            long geoSeed,
            int areaX,
            int areaZ,
            double geoTime,
            CompiledTerrainParams p
    ) {
        double midX = (areaX + 0.5) * AREA_SIZE;
        double midZ = (areaZ + 0.5) * AREA_SIZE;
        double qMidX = warpX(geoSeed, midX, midZ, p);
        double qMidZ = warpZ(geoSeed, midX, midZ, p);
        int basePx = (int) Math.floor(qMidX / p.plateCellChunks());
        int basePz = (int) Math.floor(qMidZ / p.plateCellChunks());

        float[] packed = new float[9 * PLATE_STRIDE];
        int out = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                double[] state = samplePlateState(geoSeed, basePx + dx, basePz + dz, geoTime, p);
                for (int k = 0; k < PLATE_STRIDE; k++) {
                    packed[out++] = (float) state[k];
                }
            }
        }
        return packed;
    }

    private static CompiledResourceRule[] compileResources(ResourceConfig cfg) {
        List<ResourceConfig.ResourceEntry> entries = cfg.resources;
        int count = entries.size();
        Map<String, Integer> indexById = new HashMap<>(count * 2);
        String[] normIds = new String[count];
        for (int i = 0; i < count; i++) {
            String normId = entries.get(i).id.trim().toUpperCase(Locale.ROOT);
            normIds[i] = normId;
            indexById.put(normId, i);
        }

        BiomeBand[] bands = BiomeBand.values();
        CompiledResourceRule[] compiled = new CompiledResourceRule[count];
        for (int i = 0; i < count; i++) {
            ResourceConfig.ResourceEntry e = entries.get(i);
            float[] weights = new float[bands.length];
            for (Map.Entry<String, Double> bw : e.biomeWeights.entrySet()) {
                String key = bw.getKey().trim().toUpperCase(Locale.ROOT);
                for (int b = 0; b < bands.length; b++) {
                    if (bands[b].name().equals(key)) {
                        weights[b] = bw.getValue().floatValue();
                        break;
                    }
                }
            }

            long companionMask = 0L;
            if (e.requiredCompanions != null) {
                for (String comp : e.requiredCompanions) {
                    Integer idx = indexById.get(comp.trim().toUpperCase(Locale.ROOT));
                    if (idx != null) {
                        companionMask |= (1L << idx);
                    }
                }
            }

            long ruleSalt = mix64(normIds[i].hashCode() * 0x9E3779B97F4A7C15L ^ (i * 0xBF58476D1CE4E5B9L));
            compiled[i] = new CompiledResourceRule(
                    i,
                    1L << i,
                    normIds[i],
                    weights,
                    e.minFormationTick,
                    e.maxFormationTick,
                    e.minElevMilli,
                    e.maxElevMilli,
                    e.minDepthMeters,
                    e.maxDepthMeters,
                    companionMask,
                    e.companionRadiusChunks,
                    e.meanScaleChunks,
                    e.scaleSpreadRatio,
                    e.scatterMode,
                    e.density,
                    ruleSalt
            );
        }
        return compiled;
    }

    private static AreaField computeAreaCpu(
            long geoSeed,
            int areaX,
            int areaZ,
            double geoTime,
            CompiledTerrainParams p,
            CompiledResourceRule[] rules
    ) {
        int[] elevMilli = new int[AREA_CELL_COUNT];
        float[] temp = new float[AREA_CELL_COUNT];
        float[] moisture = new float[AREA_CELL_COUNT];
        byte[] biomes = new byte[AREA_CELL_COUNT];
        float[] tectonicBandBuf = new float[AREA_CELL_COUNT];
        float[] shearRelBuf = new float[AREA_CELL_COUNT];

        int cell = p.plateCellChunks();
        int originX = areaX * AREA_SIZE;
        int originZ = areaZ * AREA_SIZE;
        double midX = originX + AREA_SIZE * 0.5;
        double midZ = originZ + AREA_SIZE * 0.5;
        int basePx = (int) Math.floor(warpX(geoSeed, midX, midZ, p) / cell);
        int basePz = (int) Math.floor(warpZ(geoSeed, midX, midZ, p) / cell);

        double[][] plates = new double[9][];
        int pIdx = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                plates[pIdx++] = samplePlateState(geoSeed, basePx + dx, basePz + dz, geoTime, p);
            }
        }

        double bw = p.boundaryWidthChunks();
        double erosionDecay = Math.exp(-p.erosionRatePerTick() * geoTime);
        double softScale = p.softScaleChunks();
        double[] dists = new double[9];
        double[] weights = new double[9];

        // 阶段 A：9 板块连续权重融合（消除次近板块切换弧痕）
        for (int lz = 0; lz < AREA_SIZE; lz++) {
            double wz = originZ + lz + 0.5;
            int row = lz << 6;
            for (int lx = 0; lx < AREA_SIZE; lx++) {
                double wx = originX + lx + 0.5;
                double qx = warpX(geoSeed, wx, wz, p);
                double qz = warpZ(geoSeed, wx, wz, p);

                double minDist = Double.POSITIVE_INFINITY;
                for (int i = 0; i < 9; i++) {
                    double d = Math.hypot(qx - plates[i][0], qz - plates[i][1]);
                    dists[i] = d;
                    if (d < minDist) {
                        minDist = d;
                    }
                }

                double wSum = 0.0;
                for (int i = 0; i < 9; i++) {
                    double w = Math.exp(-(dists[i] - minDist) / softScale);
                    weights[i] = w;
                    wSum += w;
                }

                double crustElev = 0.0;
                double contRatio = 0.0;
                for (int i = 0; i < 9; i++) {
                    double nw = weights[i] / wSum;
                    crustElev += nw * plates[i][4];
                    contRatio += nw * plates[i][5];
                }

                double tectonicDelta = 0.0;
                double band = 0.0;
                double shearRelMax = 0.0;
                double minPairBoundary = Double.POSITIVE_INFINITY;

                for (int i = 0; i < 9; i++) {
                    double wi = weights[i] / wSum;
                    if (wi < 1e-3) {
                        continue;
                    }
                    for (int j = i + 1; j < 9; j++) {
                        double wj = weights[j] / wSum;
                        double pairPresence = 4.0 * wi * wj;
                        if (pairPresence < 1e-3) {
                            continue;
                        }
                        double pairDist = Math.abs(dists[j] - dists[i]) * 0.5;
                        if (pairDist < minPairBoundary) {
                            minPairBoundary = pairDist;
                        }
                        double pairBand = Math.exp(-(pairDist * pairDist) / (2.0 * bw * bw)) * pairPresence;
                        if (pairBand < 1e-4) {
                            continue;
                        }

                        double nx = plates[j][0] - plates[i][0];
                        double nz = plates[j][1] - plates[i][1];
                        double nLen = Math.max(1e-6, Math.hypot(nx, nz));
                        nx /= nLen;
                        nz /= nLen;

                        double normSpeed = Math.max(1e-6, p.plateDriftChunksPerTick());
                        double rvx = (plates[i][2] - plates[j][2]) / normSpeed;
                        double rvz = (plates[i][3] - plates[j][3]) / normSpeed;
                        double normalRel = rvx * nx + rvz * nz;
                        double shearRel = Math.abs(rvx * nz - rvz * nx);

                        double delta;
                        if (normalRel >= 0.0) {
                            double bothCont = plates[i][5] * plates[j][5];
                            double mult = 0.90 + 0.35 * bothCont;
                            delta = pairBand * normalRel * p.convergenceUplift() * mult;
                        } else {
                            delta = pairBand * normalRel * p.divergenceRift();
                        }
                        delta += pairBand * shearRel * p.transformShearRidge();

                        tectonicDelta += delta;
                        if (pairBand > band) {
                            band = pairBand;
                        }
                        if (shearRel * pairPresence > shearRelMax) {
                            shearRelMax = shearRel * pairPresence;
                        }
                    }
                }

                double baseDetailAmp = p.oceanicReliefAmp()
                        + (p.continentalReliefAmp() - p.oceanicReliefAmp()) * contRatio;
                double bandDetailAmp = p.oceanicBandReliefAmp()
                        + (p.continentalBandReliefAmp() - p.oceanicBandReliefAmp()) * contRatio;
                double detailAmp = baseDetailAmp + band * bandDetailAmp;

                double reliefDetail = (
                        valueNoise2D(geoSeed ^ 0x7E11F1L, wx * p.reliefBaseFreq(), wz * p.reliefBaseFreq()) * 0.65
                                + valueNoise2D(geoSeed ^ 0x7E11F2L, wx * p.reliefDetailFreq(), wz * p.reliefDetailFreq()) * 0.35
                ) * detailAmp;

                double h = Math.clamp(crustElev + tectonicDelta * erosionDecay + reliefDetail, -1.0, 1.2);
                double latFactor = Math.cos(wz / WorldScaleConstants.LANDY_CHUNKS * Math.PI);
                float t = (float) Math.clamp(
                        latFactor * 0.55 - Math.max(0.0, h - p.seaLevelElev()) * 0.85,
                        -1.0,
                        1.0
                );
                double distToCoast = contRatio * Math.min(1.0, minPairBoundary / (bw * 3.0));
                float m = (float) Math.clamp(
                        0.72 - 0.36 * distToCoast - Math.max(0.0, tectonicDelta) * 0.22,
                        0.0,
                        1.0
                );

                int idx = row | lx;
                elevMilli[idx] = (int) Math.round(h * 1000.0);
                temp[idx] = t;
                moisture[idx] = m;
                biomes[idx] = (byte) classifyBiome(h, t, m, p.seaLevelElev()).ordinal();
                tectonicBandBuf[idx] = (float) band;
                shearRelBuf[idx] = (float) shearRelMax;
            }
        }

        // 阶段 B：两遍资源生成（第一遍基础资源，第二遍伴生检测过滤）
        long[] baseMasks = new long[AREA_CELL_COUNT];
        long[] finalMasks = new long[AREA_CELL_COUNT];
        short[] primaryRuleIndex = new short[AREA_CELL_COUNT];
        short[] depthMeters = new short[AREA_CELL_COUNT];
        float[] resourceRichness = new float[AREA_CELL_COUNT];
        for (int i = 0; i < AREA_CELL_COUNT; i++) {
            primaryRuleIndex[i] = -1;
        }

        for (int lz = 0; lz < AREA_SIZE; lz++) {
            int wz = originZ + lz;
            int row = lz << 6;
            for (int lx = 0; lx < AREA_SIZE; lx++) {
                int wx = originX + lx;
                int idx = row | lx;
                int elev = elevMilli[idx];
                int biomeOrd = biomes[idx] & 0xFF;
                double band = tectonicBandBuf[idx];
                double shear = shearRelBuf[idx];

                long mask = 0L;
                double bestScore = 0.0;
                short bestRule = -1;
                short bestDepth = 0;

                for (CompiledResourceRule rule : rules) {
                    if (rule.requiredCompanionMask() != 0L) {
                        continue;
                    }
                    float bwWeight = rule.biomeWeights()[biomeOrd];
                    if (bwWeight <= 0.0f || !rule.matchesTimeAndElev(geoTime, elev)) {
                        continue;
                    }
                    double strength = sampleScatterStrength(geoSeed, rule, wx, wz, elev, band, shear);
                    if (strength <= 0.0) {
                        continue;
                    }
                    mask |= rule.bit();
                    double score = strength * bwWeight;
                    if (score > bestScore) {
                        bestScore = score;
                        bestRule = (short) rule.index();
                        bestDepth = sampleDepthMeters(geoSeed, rule, wx, wz);
                    }
                }

                baseMasks[idx] = mask;
                finalMasks[idx] = mask;
                primaryRuleIndex[idx] = bestRule;
                depthMeters[idx] = bestDepth;
                resourceRichness[idx] = (float) Math.clamp(bestScore, 0.0, 1.0);
            }
        }

        for (int lz = 0; lz < AREA_SIZE; lz++) {
            int wz = originZ + lz;
            int row = lz << 6;
            for (int lx = 0; lx < AREA_SIZE; lx++) {
                int wx = originX + lx;
                int idx = row | lx;
                int elev = elevMilli[idx];
                int biomeOrd = biomes[idx] & 0xFF;
                double band = tectonicBandBuf[idx];
                double shear = shearRelBuf[idx];

                long updatedMask = finalMasks[idx];
                double bestScore = resourceRichness[idx];
                short bestRule = primaryRuleIndex[idx];
                short bestDepth = depthMeters[idx];

                for (CompiledResourceRule rule : rules) {
                    long reqMask = rule.requiredCompanionMask();
                    if (reqMask == 0L) {
                        continue;
                    }
                    float bwWeight = rule.biomeWeights()[biomeOrd];
                    if (bwWeight <= 0.0f || !rule.matchesTimeAndElev(geoTime, elev)) {
                        continue;
                    }
                    long nearbyMask = computeCompanionMask(baseMasks, lx, lz, rule.companionRadiusChunks());
                    if ((nearbyMask & reqMask) != reqMask) {
                        continue;
                    }
                    double strength = sampleScatterStrength(geoSeed, rule, wx, wz, elev, band, shear);
                    if (strength <= 0.0) {
                        continue;
                    }
                    updatedMask |= rule.bit();
                    double score = strength * bwWeight;
                    if (score > bestScore) {
                        bestScore = score;
                        bestRule = (short) rule.index();
                        bestDepth = sampleDepthMeters(geoSeed, rule, wx, wz);
                    }
                }

                finalMasks[idx] = updatedMask;
                primaryRuleIndex[idx] = bestRule;
                depthMeters[idx] = bestDepth;
                resourceRichness[idx] = (float) Math.clamp(bestScore, 0.0, 1.0);
            }
        }

        return new AreaField(
                areaX,
                areaZ,
                elevMilli,
                temp,
                moisture,
                biomes,
                finalMasks,
                primaryRuleIndex,
                depthMeters,
                resourceRichness
        );
    }

    private static double warpX(long geoSeed, double wx, double wz, CompiledTerrainParams p) {
        return wx
                + valueNoise2D(geoSeed ^ 0x51A7E1L, wx * p.warpFreq(), wz * p.warpFreq()) * p.warpAmpChunks()
                + valueNoise2D(geoSeed ^ 0x51A7E2L, wx * p.warpDetailFreq(), wz * p.warpDetailFreq())
                * p.warpDetailAmpChunks();
    }

    private static double warpZ(long geoSeed, double wx, double wz, CompiledTerrainParams p) {
        return wz
                + valueNoise2D(geoSeed ^ 0x51A7E3L, wx * p.warpFreq() + 19.3, wz * p.warpFreq() - 11.7)
                * p.warpAmpChunks()
                + valueNoise2D(geoSeed ^ 0x51A7E4L, wx * p.warpDetailFreq() - 7.1, wz * p.warpDetailFreq() + 13.4)
                * p.warpDetailAmpChunks();
    }

    private static double valueNoise2D(long seed, double x, double z) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fz = fz * fz * (3.0 - 2.0 * fz);

        double n00 = unit01(mix64(seed ^ (x0 * 0x9E3779B97F4A7C15L) ^ (z0 * 0xBF58476D1CE4E5B9L))) * 2.0 - 1.0;
        double n10 = unit01(mix64(seed ^ ((x0 + 1) * 0x9E3779B97F4A7C15L) ^ (z0 * 0xBF58476D1CE4E5B9L))) * 2.0 - 1.0;
        double n01 = unit01(mix64(seed ^ (x0 * 0x9E3779B97F4A7C15L) ^ ((z0 + 1) * 0xBF58476D1CE4E5B9L))) * 2.0 - 1.0;
        double n11 = unit01(mix64(seed ^ ((x0 + 1) * 0x9E3779B97F4A7C15L) ^ ((z0 + 1) * 0xBF58476D1CE4E5B9L))) * 2.0 - 1.0;

        double nx0 = n00 + (n10 - n00) * fx;
        double nx1 = n01 + (n11 - n01) * fx;
        return nx0 + (nx1 - nx0) * fz;
    }

    private static long computeCompanionMask(
            long[] baseMasks,
            int lx,
            int lz,
            int radiusChunks
    ) {
        int x0 = Math.max(0, lx - radiusChunks);
        int x1 = Math.min(AREA_SIZE - 1, lx + radiusChunks);
        int z0 = Math.max(0, lz - radiusChunks);
        int z1 = Math.min(AREA_SIZE - 1, lz + radiusChunks);
        long mask = 0L;
        for (int z = z0; z <= z1; z++) {
            int row = z << 6;
            for (int x = x0; x <= x1; x++) {
                mask |= baseMasks[row | x];
            }
        }
        return mask;
    }

    private static double sampleScatterStrength(
            long geoSeed,
            CompiledResourceRule rule,
            int worldChunkX,
            int worldChunkZ,
            int elevMilli,
            double tectonicBand,
            double shearRel
    ) {
        double density = rule.density();
        if (density <= 0.0) {
            return 0.0;
        }
        long baseSeed = geoSeed ^ rule.ruleSalt();

        return switch (rule.scatterMode()) {
            case UNIFORM -> sampleUniform(baseSeed, worldChunkX, worldChunkZ, density);
            case CLUSTER -> sampleCluster(
                    baseSeed,
                    worldChunkX,
                    worldChunkZ,
                    rule.meanScaleChunks(),
                    rule.scaleSpreadRatio(),
                    density
            );
            case VEIN -> sampleVein(
                    baseSeed,
                    worldChunkX,
                    worldChunkZ,
                    rule.meanScaleChunks(),
                    rule.scaleSpreadRatio(),
                    density,
                    tectonicBand,
                    shearRel
            );
            case STRATA -> sampleStrata(
                    baseSeed,
                    worldChunkX,
                    worldChunkZ,
                    elevMilli,
                    rule.minElevMilli(),
                    rule.maxElevMilli(),
                    rule.meanScaleChunks(),
                    density
            );
        };
    }

    private static double sampleUniform(long seed, int wx, int wz, double density) {
        long h = mix64(
                seed ^ (wx * 0x9E3779B97F4A7C15L) ^ (wz * 0xBF58476D1CE4E5B9L) ^ 0x11A3L
        );
        double roll = unit01(h);
        if (roll >= density) {
            return 0.0;
        }
        return Math.clamp(1.0 - (roll / density) * 0.55, 0.25, 1.0);
    }

    private static double sampleCluster(
            long seed,
            int wx,
            int wz,
            double meanScaleChunks,
            double spreadRatio,
            double density
    ) {
        int cellSpan = Math.max(4, (int) Math.round(meanScaleChunks * 3.0));
        int baseCx = Math.floorDiv(wx, cellSpan);
        int baseCz = Math.floorDiv(wz, cellSpan);
        double best = 0.0;

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = baseCx + dx;
                int cz = baseCz + dz;
                long cellHash = mix64(
                        seed ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xBF58476D1CE4E5B9L) ^ 0x22B4L
                );
                if (unit01(cellHash) >= density) {
                    continue;
                }
                double centerX = (cx + 0.15 + 0.70 * unit01(mix64(cellHash ^ 0x1L))) * cellSpan;
                double centerZ = (cz + 0.15 + 0.70 * unit01(mix64(cellHash ^ 0x2L))) * cellSpan;
                double radius = Math.max(
                        1.0,
                        sampleScaleAroundMean(cellHash ^ 0x3L, meanScaleChunks, spreadRatio)
                );
                double dist = Math.hypot(wx - centerX, wz - centerZ);
                if (dist >= radius) {
                    continue;
                }
                double t = 1.0 - (dist / radius);
                double smooth = t * t * (3.0 - 2.0 * t);
                if (smooth > best) {
                    best = smooth;
                }
            }
        }
        return best;
    }

    private static double sampleVein(
            long seed,
            int wx,
            int wz,
            double meanScaleChunks,
            double spreadRatio,
            double density,
            double tectonicBand,
            double shearRel
    ) {
        double width = Math.max(1.0, sampleScaleAroundMean(seed ^ 0x33C5L, meanScaleChunks, spreadRatio));
        double length = width * 4.5;
        int cellSpan = Math.max(8, (int) Math.round(length * 1.4));
        int baseCx = Math.floorDiv(wx, cellSpan);
        int baseCz = Math.floorDiv(wz, cellSpan);
        double tectonicBoost = 0.55 + 0.45 * tectonicBand + Math.min(0.25, shearRel * 0.30);
        double effectiveChance = Math.min(1.0, density * tectonicBoost);
        double best = 0.0;

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = baseCx + dx;
                int cz = baseCz + dz;
                long h = mix64(
                        seed ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xBF58476D1CE4E5B9L) ^ 0x44D6L
                );
                if (unit01(h) >= effectiveChance) {
                    continue;
                }
                double ox = (cx + 0.2 + 0.6 * unit01(mix64(h ^ 0x11L))) * cellSpan;
                double oz = (cz + 0.2 + 0.6 * unit01(mix64(h ^ 0x12L))) * cellSpan;
                double theta = unit01(mix64(h ^ 0x13L)) * Math.PI;
                double cos = Math.cos(theta);
                double sin = Math.sin(theta);

                double rx = wx - ox;
                double rz = wz - oz;
                double along = rx * cos + rz * sin;
                if (Math.abs(along) >= length * 0.5) {
                    continue;
                }
                double bend = Math.sin(along / Math.max(2.0, width * 1.6)) * width * 0.45;
                double across = Math.abs(-rx * sin + rz * cos - bend);
                if (across >= width) {
                    continue;
                }
                double acrossFalloff = 1.0 - (across / width);
                double alongFalloff = 1.0 - (Math.abs(along) / (length * 0.5));
                double score = Math.clamp(
                        acrossFalloff * (0.45 + 0.55 * alongFalloff) * tectonicBoost,
                        0.0,
                        1.0
                );
                if (score > best) {
                    best = score;
                }
            }
        }
        return best;
    }

    private static double sampleStrata(
            long seed,
            int wx,
            int wz,
            int elevMilli,
            int minElevMilli,
            int maxElevMilli,
            double meanScaleChunks,
            double density
    ) {
        double elevSpan = Math.max(1.0, maxElevMilli - minElevMilli);
        double normElev = (elevMilli - minElevMilli) / elevSpan;
        double waveScale = Math.max(4.0, meanScaleChunks * 4.0);
        double warp = Math.sin(
                (wx * 0.73 + wz * 0.41) / waveScale + unit01(seed ^ 0x55E7L) * Math.PI * 2.0
        ) * 0.08;
        double layerCoord = Math.clamp(normElev + warp, 0.0, 1.0);

        double bandPhase = Math.sin(layerCoord * Math.PI * 3.0) * 0.5 + 0.5;
        double threshold = 1.0 - density;
        if (bandPhase <= threshold) {
            return 0.0;
        }
        return Math.clamp((bandPhase - threshold) / Math.max(1e-4, density), 0.15, 1.0);
    }

    private static double sampleScaleAroundMean(long seed, double meanScale, double spreadRatio) {
        double u1 = unit01(mix64(seed ^ 0xA24BAED4963EE407L));
        double u2 = unit01(mix64(seed ^ 0x9FB21C651E98DF25L));
        double centered = (u1 + u2) - 1.0;
        return Math.max(0.5, meanScale * (1.0 + centered * spreadRatio));
    }

    private static short sampleDepthMeters(long geoSeed, CompiledResourceRule rule, int wx, int wz) {
        int minD = rule.minDepthMeters();
        int maxD = rule.maxDepthMeters();
        if (maxD <= minD) {
            return (short) minD;
        }
        long h = mix64(
                geoSeed ^ rule.ruleSalt() ^ (wx * 0xD1B54A32D192ED03L) ^ (wz * 0x94D049BB133111EBL)
        );
        return (short) (minD + (int) Math.floor(unit01(h) * (maxD - minD + 1)));
    }

    private static double[] samplePlateState(
            long geoSeed,
            int px,
            int pz,
            double geoTime,
            CompiledTerrainParams p
    ) {
        long h = mix64(geoSeed ^ (px * 0x9E3779B97F4A7C15L) ^ (pz * 0xBF58476D1CE4E5B9L));
        double halfMargin = (1.0 - p.plateJitter()) * 0.5;
        double x0 = (px + halfMargin + unit01(h) * p.plateJitter()) * p.plateCellChunks();
        double z0 = (pz + halfMargin + unit01(mix64(h ^ 0x11L)) * p.plateJitter()) * p.plateCellChunks();

        double angle = unit01(mix64(h ^ 0x22L)) * Math.PI * 2.0;
        double speed = p.plateDriftChunksPerTick() * (0.4 + 1.2 * unit01(mix64(h ^ 0x33L)));
        double vx = Math.cos(angle) * speed;
        double vz = Math.sin(angle) * speed;

        boolean continental = unit01(mix64(h ^ 0x44L)) < p.continentalRatio();
        double baseElev = continental ? p.continentalBaseElev() : p.oceanicBaseElev();

        return new double[]{
                x0 + vx * geoTime,
                z0 + vz * geoTime,
                vx,
                vz,
                baseElev,
                continental ? 1.0 : 0.0
        };
    }

    private static BiomeBand classifyBiome(double h, float t, float m, double seaLevel) {
        if (h < seaLevel - 0.10) {
            return BiomeBand.OCEAN;
        }
        if (h < seaLevel) {
            return BiomeBand.COAST;
        }
        if (h > 0.36) {
            return t < -0.14f ? BiomeBand.TUNDRA : BiomeBand.MOUNTAINS;
        }
        if (t < -0.16f) {
            return BiomeBand.TUNDRA;
        }
        if (t < -0.02f) {
            return m > 0.46f ? BiomeBand.TAIGA : BiomeBand.STEPPE;
        }
        if (t > 0.10f && m < 0.44f) {
            return BiomeBand.DESERT;
        }
        if (m < 0.47f) {
            return BiomeBand.STEPPE;
        }
        if (m > 0.53f) {
            return BiomeBand.FOREST;
        }
        return BiomeBand.PLAINS;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit01(long hash) {
        return (hash >>> 11) * (1.0 / (1L << 53));
    }
}
