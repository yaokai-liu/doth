package loi.doth.world.engine.generation;

import loi.doth.config.EvolutionConfig;
import loi.doth.world.data.Phonology.BiomeStyle;
import loi.doth.world.data.Settlement.SettlementPoint;

import java.util.ArrayList;
import java.util.List;

public final class ChunkFieldSampler {

    public static final double MARITIME_SPAWN_KEEP_CHANCE = 0.16;
    public static final double MIN_MARITIME_SPACING_MULTIPLIER = 2.2;

    /** 逻辑群系带（不包含任何颜色或 UI 文本，真机中按 Biome Tag 映射） */
    public enum BiomeBand {
        OCEAN(BiomeStyle.MARITIME, 0.0),
        COAST(BiomeStyle.MARITIME, 0.78),
        SWAMP(BiomeStyle.MARITIME, 0.46),
        DESERT(BiomeStyle.DESERT, 0.52),
        STEPPE(BiomeStyle.DESERT, 0.74),
        PLAINS(BiomeStyle.NEUTRAL, 0.90),
        FOREST(BiomeStyle.NEUTRAL, 0.80),
        TAIGA(BiomeStyle.ICE_CAVE, 0.60),
        TUNDRA(BiomeStyle.ICE_CAVE, 0.36),
        MOUNTAINS(BiomeStyle.NEUTRAL, 0.58),
        VOLCANIC(BiomeStyle.NEUTRAL, 0.42),
        ICE_CAVES(BiomeStyle.ICE_CAVE, 0.48);

        private final BiomeStyle preferredStyle;
        private final double baseSuitability;

        BiomeBand(BiomeStyle preferredStyle, double baseSuitability) {
            this.preferredStyle = preferredStyle;
            this.baseSuitability = baseSuitability;
        }

        public BiomeStyle preferredStyle() {
            return preferredStyle;
        }

        public double baseSuitability() {
            return baseSuitability;
        }
    }

    /** 真机与无头模拟共用的区块群系与高程查询接口 */
    @FunctionalInterface
    public interface BiomeSampler {
        BiomeBand sampleChunk(int chunkX, int chunkZ);

        default BiomeBand sampleChunkAtEra(int chunkX, int chunkZ, int era) {
            return sampleChunk(chunkX, chunkZ);
        }

        default int sampleElevationMilliAtEra(int chunkX, int chunkZ, int era) {
            return 0;
        }
    }

    /** 预设储量的资源点（按 geography.gen.cfg.json 的 ResourceCatalog 标记可配置品类 ID） */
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
            String resourceKind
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
                    ResourceCatalog.defaults().fallbackId()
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

    private ChunkFieldSampler() {}

    /** 委托 TerrainSimulator：先跑前史地质模拟，此后每 era 慢速推进地质轮次 */
    public static BiomeSampler mockSampler(long geoSeed) {
        loi.doth.world.data.Geography.TerrainParams tp = TerrainSimulator.activeParams();
        return mockSampler(
                geoSeed,
                tp.prehistoryTicks(),
                tp.geoTicksPerEra()
        );
    }

    public static BiomeSampler mockSampler(long geoSeed, int preHistoryTicks, int ticksPerEra) {
        int safePre = Math.max(100, preHistoryTicks);
        int safeStep = Math.max(1, ticksPerEra);
        return new BiomeSampler() {
            @Override
            public BiomeBand sampleChunk(int chunkX, int chunkZ) {
                return TerrainSimulator.sampleBiomeAtTick(geoSeed, chunkX, chunkZ, safePre);
            }

            @Override
            public BiomeBand sampleChunkAtEra(int chunkX, int chunkZ, int era) {
                int geoTick = safePre + Math.max(0, era) * safeStep;
                return TerrainSimulator.sampleBiomeAtTick(geoSeed, chunkX, chunkZ, geoTick);
            }

            @Override
            public int sampleElevationMilliAtEra(int chunkX, int chunkZ, int era) {
                int geoTick = safePre + Math.max(0, era) * safeStep;
                return TerrainSimulator.sampleElevationMilliAtTick(geoSeed, chunkX, chunkZ, geoTick);
            }
        };
    }

    /** 返回聚落周边采样点已覆盖的资源品类 long 位掩码（最多支持 64 种配置品类） */
    public static long sampleLocalResourceMask(
            long geoSeed,
            BiomeSampler sampler,
            int chunkX,
            int chunkZ,
            int era,
            ResourceCatalog catalog
    ) {
        long mask = 0L;
        int radius = 12;
        int[] offsets = {0, -radius, radius};
        for (int oz : offsets) {
            for (int ox : offsets) {
                int sx = chunkX + ox;
                int sz = chunkZ + oz;
                BiomeBand b = sampler.sampleChunkAtEra(sx, sz, era);
                int elev = sampler.sampleElevationMilliAtEra(sx, sz, era);
                String kindId = TerrainSimulator.classifyResourceAt(geoSeed, b, sx, sz, elev, catalog);
                mask |= catalog.bitOf(kindId);
            }
        }
        return mask;
    }

    /** 判定海域与浅海边缘是否允许生成渔猎/海贸聚落 */
    public static boolean allowMaritimeSite(
            BiomeSampler sampler,
            long seed,
            int chunkX,
            int chunkZ,
            int era,
            List<SettlementPoint> existing,
            double baseMinSpacing
    ) {
        BiomeBand biome = sampler.sampleChunkAtEra(chunkX, chunkZ, era);
        int elevMilli = sampler.sampleElevationMilliAtEra(chunkX, chunkZ, era);
        boolean deepOcean = TerrainSimulator.isDeepOcean(biome, elevMilli);
        boolean shallowWater = TerrainSimulator.isShallowWaterSite(biome, elevMilli);
        if (!deepOcean && !shallowWater) {
            return true;
        }
        if (deepOcean) {
            return false;
        }
        if (unit01(SeedUtils.mix64(seed ^ 0x5A17L)) >= MARITIME_SPAWN_KEEP_CHANCE) {
            return false;
        }
        double maritimeMinDist = baseMinSpacing * MIN_MARITIME_SPACING_MULTIPLIER;
        for (SettlementPoint other : existing) {
            if (other.biome() == BiomeBand.COAST || other.biome() == BiomeBand.OCEAN) {
                if (Math.hypot(other.chunkX() - chunkX, other.chunkZ() - chunkZ) < maritimeMinDist) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 文化或政权在目标群系上的扩张距离倍率（越小越容易吸附该群系） */
    public static double biomeCostMultiplier(BiomeStyle style, BiomeBand biome) {
        if (style == biome.preferredStyle() && style != BiomeStyle.NEUTRAL) {
            return 0.54;
        }
        if (biome == BiomeBand.OCEAN && style != BiomeStyle.MARITIME) {
            return 2.15;
        }
        if (biome == BiomeBand.MOUNTAINS || biome == BiomeBand.VOLCANIC) {
            return 1.28;
        }
        return 1.0;
    }

    /** 坐标域扭曲偏移量，使疆域边缘贴合自然地形起伏 */
    public static double warpCoord(long seed, int chunkX, int chunkZ, boolean xAxis) {
        long salt = xAxis ? 0x44D4L : 0x55E5L;
        return fbm(seed ^ salt, chunkX * 0.08, chunkZ * 0.08) * 5.5;
    }

    /** 采样指定区块的初始资源富集度 [0, 1] */
    public static double sampleResourceRichness(long worldSeed, BiomeBand biome, int chunkX, int chunkZ) {
        double vein = fbm(worldSeed ^ 0x77A7L, chunkX * 0.085 + 3.1, chunkZ * 0.085 - 4.7) * 0.5 + 0.5;
        double biomeBonus = switch (biome) {
            case VOLCANIC -> 0.30;
            case MOUNTAINS -> 0.26;
            case ICE_CAVES -> 0.24;
            case COAST -> 0.18;
            case SWAMP, TAIGA -> 0.16;
            case FOREST, DESERT -> 0.14;
            case TUNDRA -> 0.12;
            case STEPPE -> 0.10;
            case PLAINS -> 0.08;
            case OCEAN -> 0.0;
        };
        return Math.clamp(vein * 0.76 + biomeBonus, 0.0, 1.0);
    }

    /** 综合资源富集度与 Biome 基础宜居度的选址评分 [0, 1] */
    /** 综合资源富集度、群系宜居度、真实高程与局部坡度的选址评分 [0, 1] */
    public static double evaluateSiteScore(
            long worldSeed,
            BiomeBand biome,
            int chunkX,
            int chunkZ,
            double resourceWeight
    ) {
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        int preTick = TerrainSimulator.activeParams().prehistoryTicks();
        int h = TerrainSimulator.sampleElevationMilliAtTick(geoSeed, chunkX, chunkZ, preTick);
        int hx = TerrainSimulator.sampleElevationMilliAtTick(geoSeed, chunkX + 2, chunkZ, preTick);
        int hz = TerrainSimulator.sampleElevationMilliAtTick(geoSeed, chunkX, chunkZ + 2, preTick);
        double slope = Math.hypot(hx - h, hz - h);

        double elevFactor;
        if (h < -100) {
            elevFactor = 0.0;
        } else if (h < -20) {
            elevFactor = 0.72;
        } else if (h <= 180) {
            elevFactor = 1.0;
        } else if (h <= 260) {
            elevFactor = 1.0 - (h - 180) / 80.0 * 0.35;
        } else {
            elevFactor = Math.max(0.18, 0.65 - (h - 260) / 300.0 * 0.47);
        }
        double slopePenalty = Math.clamp(slope / 90.0, 0.0, 0.55);
        double terrainSuitability = Math.clamp(
                biome.baseSuitability() * (0.45 + 0.55 * elevFactor) * (1.0 - slopePenalty),
                0.0,
                1.0
        );

        double resource = sampleResourceRichness(worldSeed, biome, chunkX, chunkZ);
        double w = Math.clamp(resourceWeight, 0.0, 1.0);
        return resource * w + terrainSuitability * (1.0 - w);
    }

    /** 按据点坐标、群系与 EvolutionConfig 预设周边资源点及储量（兼容旧签名） */
    public static List<ResourceDeposit> buildDepositsForSite(
            long worldSeed,
            String idPrefix,
            long siteSeed,
            BiomeBand biome,
            double chunkX,
            double chunkZ,
            String ownerPolityId,
            EvolutionConfig ecoCfg
    ) {
        return buildDepositsForSite(
                worldSeed,
                idPrefix,
                siteSeed,
                biome,
                chunkX,
                chunkZ,
                ownerPolityId,
                ecoCfg,
                ResourceCatalog.defaults()
        );
    }

    /** 按据点坐标、群系、EvolutionConfig 与 ResourceCatalog 预设周边资源点及储量 */
    public static List<ResourceDeposit> buildDepositsForSite(
            long worldSeed,
            String idPrefix,
            long siteSeed,
            BiomeBand biome,
            double chunkX,
            double chunkZ,
            String ownerPolityId,
            EvolutionConfig ecoCfg,
            ResourceCatalog catalog
    ) {
        EvolutionConfig.DepositSettings d = ecoCfg.deposits;
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long depSeed = SeedUtils.mix64(worldSeed ^ siteSeed ^ 0x243F6A8885A308D3L);
        int icx = (int) Math.floor(chunkX);
        int icz = (int) Math.floor(chunkZ);
        double richness = sampleResourceRichness(worldSeed, biome, icx, icz);
        int elevMilli = TerrainSimulator.sampleElevationMilliAtTick(
                geoSeed,
                icx,
                icz,
                TerrainSimulator.activeParams().prehistoryTicks()
        );
        int span = Math.max(1, d.maxDepositsPerSite - d.minDepositsPerSite + 1);
        int count = d.minDepositsPerSite + (int) Math.floor(unit01(depSeed) * span);

        List<ResourceDeposit> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long s = SeedUtils.mix64(depSeed ^ (i * 0x9E3779B97F4A7C15L));
            double ox = chunkX + (unit01(s) * 2.0 - 1.0) * d.scatterRadiusChunks;
            double oz = chunkZ + (unit01(SeedUtils.mix64(s ^ 3L)) * 2.0 - 1.0) * d.scatterRadiusChunks;
            double baseReserve = d.baseReserveMin
                    + richness * d.baseReserveRichnessScale
                    + unit01(SeedUtils.mix64(s ^ 7L)) * d.baseReserveJitter;
            double hiddenReserve = d.hiddenReserveMin + richness * d.hiddenReserveRichnessScale;
            double unlockTech = d.unlockTechBase
                    + i * d.unlockTechPerIndex
                    + unit01(SeedUtils.mix64(s ^ 11L)) * d.unlockTechJitter;
            double maxYield = d.maxYieldBase + richness * d.maxYieldRichnessScale;
            String resourceKind = TerrainSimulator.classifyResourceAt(
                    geoSeed,
                    biome,
                    (int) Math.floor(ox),
                    (int) Math.floor(oz),
                    elevMilli,
                    catalog
            );
            list.add(new ResourceDeposit(
                    idPrefix + "_R" + i,
                    ox,
                    oz,
                    baseReserve,
                    hiddenReserve,
                    unlockTech,
                    maxYield,
                    d.techYieldMultiplier,
                    ownerPolityId,
                    resourceKind
            ));
        }
        return list;
    }

    public static double unit01(long hash) {
        return (hash >>> 11) * (1.0 / (1L << 53));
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
