package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.SettlementEvaluator.SettlementFieldParams;
import loi.doth.world.engine.generation.SettlementEvaluator.SettlementPoint;
import loi.doth.world.engine.generation.config.CultureGenConfig;
import loi.doth.world.engine.generation.config.DungeonGenConfig;
import loi.doth.world.engine.generation.config.PolityGenConfig;
import loi.doth.world.engine.generation.config.WorldSpaceConfig;
import loi.doth.world.model.data.Culture;
import loi.doth.world.model.data.Dungeon;
import loi.doth.world.model.data.Geography;
import loi.doth.world.model.data.Polity;
import loi.doth.world.model.data.WorldSpaceSnapshot;
import loi.doth.world.model.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.model.data.WorldSpaceSnapshot.TerritoryField;

import java.util.ArrayList;
import java.util.List;

public class WorldSpaceGenerator {

    @FunctionalInterface
    public interface BiomeSampler {
        String sampleBiome(double worldX, double worldY);
    }

    public record GeneratedWorldSpace(
            List<Culture> cultures,
            List<Polity> polities,
            List<Dungeon> dungeons,
            WorldSpaceSnapshot snapshot
    ) {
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
}
