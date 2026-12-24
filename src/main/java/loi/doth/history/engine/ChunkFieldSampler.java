package loi.doth.history.engine;

import loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle;

public final class ChunkFieldSampler {

    /** 逻辑群系带（不包含任何颜色或 UI 文本，真机中按 Biome Tag 映射） */
    public enum BiomeBand {
        OCEAN(BiomeStyle.MARITIME),
        COAST(BiomeStyle.MARITIME),
        DESERT(BiomeStyle.DESERT),
        PLAINS(BiomeStyle.NEUTRAL),
        FOREST(BiomeStyle.NEUTRAL),
        MOUNTAINS(BiomeStyle.NEUTRAL),
        ICE_CAVES(BiomeStyle.ICE_CAVE);

        private final BiomeStyle preferredStyle;

        BiomeBand(BiomeStyle preferredStyle) {
            this.preferredStyle = preferredStyle;
        }

        public BiomeStyle preferredStyle() {
            return preferredStyle;
        }
    }

    /** 真机与无头模拟共用的区块群系查询接口 */
    @FunctionalInterface
    public interface BiomeSampler {
        BiomeBand sampleChunk(int chunkX, int chunkZ);
    }

    private ChunkFieldSampler() {}

    /** 开发期使用的确定性群系场 */
    public static BiomeSampler mockSampler(long geoSeed) {
        return (chunkX, chunkZ) -> {
            double continental = fbm(geoSeed ^ 0x11A1L, chunkX * 0.045, chunkZ * 0.045);
            double temp = fbm(geoSeed ^ 0x22B2L, chunkX * 0.038 + 19.3, chunkZ * 0.038 - 7.1);
            double frostPocket = fbm(geoSeed ^ 0x33C3L, chunkX * 0.09 - 5.4, chunkZ * 0.09 + 12.8);

            if (continental < -0.22) return BiomeBand.OCEAN;
            if (continental < -0.11) return BiomeBand.COAST;
            if (temp < -0.18 && frostPocket > 0.05) return BiomeBand.ICE_CAVES;
            if (temp > 0.22) return BiomeBand.DESERT;
            if (continental > 0.34) return BiomeBand.MOUNTAINS;
            if (frostPocket > 0.14) return BiomeBand.FOREST;
            return BiomeBand.PLAINS;
        };
    }

    /** 文化或政权在目标群系上的扩张距离倍率（越小越容易吸附该群系） */
    public static double biomeCostMultiplier(BiomeStyle style, BiomeBand biome) {
        if (style == biome.preferredStyle() && style != BiomeStyle.NEUTRAL) {
            return 0.58;
        }
        if (biome == BiomeBand.OCEAN && style != BiomeStyle.MARITIME) {
            return 2.35;
        }
        if (biome == BiomeBand.MOUNTAINS) {
            return 1.38;
        }
        return 1.0;
    }

    /** 坐标域扭曲偏移量，使疆域边缘贴合自然地形起伏 */
    public static double warpCoord(long seed, int chunkX, int chunkZ, boolean xAxis) {
        long salt = xAxis ? 0x44D4L : 0x55E5L;
        return fbm(seed ^ salt, chunkX * 0.08, chunkZ * 0.08) * 5.5;
    }

    private static double fbm(long seed, double x, double z) {
        double value = 0.0;
        double amp = 0.55;
        double freq = 1.0;
        for (int o = 0; o < 3; o++) {
            value += valueNoise(seed + o * 1013L, x * freq, z * freq) * amp;
            freq *= 2.02;
            amp *= 0.48;
        }
        return value;
    }

    private static double valueNoise(long seed, double x, double z) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = smooth(x - x0);
        double fz = smooth(z - z0);

        double n00 = hashUnit(seed, x0, z0);
        double n10 = hashUnit(seed, x0 + 1, z0);
        double n01 = hashUnit(seed, x0, z0 + 1);
        double n11 = hashUnit(seed, x0 + 1, z0 + 1);

        double nx0 = n00 + (n10 - n00) * fx;
        double nx1 = n01 + (n11 - n01) * fx;
        return nx0 + (nx1 - nx0) * fz;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hashUnit(long seed, int x, int z) {
        long h = SeedUtils.mix64(seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xBF58476D1CE4E5B9L));
        return ((h >>> 11) * (1.0 / (1L << 53))) * 2.0 - 1.0;
    }
}
