package loi.doth.world.engine.generation;

import loi.doth.world.data.Settlement.SettlementFieldParams;
import loi.doth.world.data.Settlement.SettlementPoint;
import loi.doth.world.engine.generation.config.CultureGenConfig;
import loi.doth.world.engine.generation.config.DungeonGenConfig;
import loi.doth.world.engine.generation.config.PolityGenConfig;
import loi.doth.world.engine.generation.config.WorldSpaceConfig;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.data.Culture;
import loi.doth.world.data.Geography;
import loi.doth.world.data.Polity;
import loi.doth.world.data.WorldSpaceSnapshot;
import loi.doth.world.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.data.WorldSpaceSnapshot.TerritoryField;
import loi.doth.world.data.WorldSpaceSnapshot.GeneratedWorldSpace;

import java.util.ArrayList;
import java.util.List;

public class WorldSpaceGenerator {
    private static final double MARITIME_SPAWN_KEEP_CHANCE = 0.16;
    private static final double MIN_MARITIME_SPACING_MULTIPLIER = 2.2;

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

    /** 委托 TerrainSimulator：先跑前史地质模拟，此后每 era 慢速推进地质轮次 */
    public static BiomeSampler mockSampler(long geoSeed) {
        return mockSampler(
                geoSeed,
                TerrainSimulator.DEFAULT_PREHISTORY_TICKS,
                TerrainSimulator.DEFAULT_GEO_TICKS_PER_ERA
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

    public static GeneratedWorldSpace generate(long worldSeed, List<Geography> regions) {
        return generate(
                worldSeed,
                regions,
                WorldSpaceConfig.loadStrict(),
                CultureGenConfig.loadStrict(),
                PolityGenConfig.loadStrict(),
                DungeonGenConfig.loadStrict(),
                null
        );
    }

    public static GeneratedWorldSpace generate(
            long worldSeed,
            List<Geography> regions,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg
    ) {
        return generate(worldSeed, regions, spaceCfg, cultureCfg, polityCfg, dungeonCfg, null);
    }

    public static GeneratedWorldSpace generate(
            long worldSeed,
            List<Geography> regions,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg,
            BiomeSampler biomeSampler
    ) {
        int halfWindow = Math.max(
                spaceCfg.settlements.cellSizeChunks * 4,
                (int) Math.ceil(spaceCfg.settlements.minSpacingChunks * 2.0)
        );
        ChunkFieldSampler.BiomeSampler sampler =
                ChunkFieldSampler.mockSampler(SeedUtils.getGeoSeed(worldSeed));
        return seedInitialWindow(
                worldSeed,
                sampler,
                -halfWindow,
                -halfWindow,
                halfWindow,
                halfWindow,
                spaceCfg,
                cultureCfg,
                polityCfg,
                dungeonCfg
        );
    }

    /** 按无限网格窗口执行 Era 0 初始落盘（仅播种初始 Culture / Polity / Settlement，不做演化） */
    public static GeneratedWorldSpace seedInitialWindow(
            long worldSeed,
            ChunkFieldSampler.BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            WorldSpaceConfig spaceCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            DungeonGenConfig dungeonCfg
    ) {
        SettlementFieldParams params = SettlementFieldParams.fromConfig(spaceCfg);
        int pad = (int) Math.ceil(spaceCfg.settlements.minSpacingChunks)
                + spaceCfg.settlements.cellSizeChunks;

        List<SettlementPoint> seeds = SettlementEvaluator.querySettlementsInChunkBox(
                worldSeed,
                sampler,
                minChunkX - pad,
                minChunkZ - pad,
                maxChunkX + pad,
                maxChunkZ + pad,
                params
        );

        List<Culture> cultures = new ArrayList<>(seeds.size());
        List<Polity> polities = new ArrayList<>(seeds.size());
        List<Settlement> settlements = new ArrayList<>(seeds.size());

        for (SettlementPoint sp : seeds) {
            Culture culture = CultureGenerator.generateCulture(List.of(), sp.seed(), cultureCfg);
            String biomeName = sp.biome().name();
            String livelihood = polityCfg.resolveSubsistence(biomeName);
            Polity polity = new Polity(
                    sp.polityId(),
                    sp.cultureId(),
                    biomeName,
                    livelihood,
                    biomeName,
                    sp.seed()
            );
            polity.getTerritories().add(sp.settlementId());

            cultures.add(culture);
            polities.add(polity);
            settlements.add(new Settlement(
                    sp.settlementId(),
                    sp.settlementId(),
                    sp.chunkX(),
                    sp.chunkZ(),
                    sp.cultureId(),
                    sp.polityId(),
                    true
            ));
        }

        double span = Math.max(maxChunkX - minChunkX, maxChunkZ - minChunkZ);
        WorldSpaceSnapshot snapshot = new WorldSpaceSnapshot(
                span,
                new TerritoryField(0, List.of(), List.of(), List.of()),
                settlements,
                List.of(),
                List.of()
        );
        return new GeneratedWorldSpace(cultures, polities, List.of(), snapshot);
    }

    private static boolean allowMaritimeSite(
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
        boolean isWaterSite = (biome == BiomeBand.OCEAN) || (biome == BiomeBand.COAST && elevMilli < -15);
        if (!isWaterSite) {
            return true;
        }
        // 深海直接禁止建城，只允许浅海边缘的渔猎/海贸聚落
        if (biome == BiomeBand.OCEAN || elevMilli < -95) {
            return false;
        }
        if (ChunkFieldSampler.unit01(SeedUtils.mix64(seed ^ 0x5A17L)) >= MARITIME_SPAWN_KEEP_CHANCE) {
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
}
