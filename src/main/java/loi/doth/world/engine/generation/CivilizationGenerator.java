package loi.doth.world.engine.generation;

import loi.doth.config.CivilizationConfig;
import loi.doth.config.CultureGenConfig;
import loi.doth.config.GeographyGenConfig;
import loi.doth.config.MonumentGenConfig;
import loi.doth.config.PolityGenConfig;
import loi.doth.world.data.Culture;
import loi.doth.world.data.Geography;
import loi.doth.world.data.Polity;
import loi.doth.world.data.Settlement.SettlementFieldParams;
import loi.doth.world.data.Settlement.SettlementPoint;
import loi.doth.world.data.WorldSpaceSnapshot;
import loi.doth.world.data.WorldSpaceSnapshot.Civilization;
import loi.doth.world.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.data.WorldSpaceSnapshot.TerritoryField;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CivilizationGenerator {

    public static Civilization generate(long worldSeed, List<Geography> regions) {
        return generate(
                worldSeed,
                regions,
                GeographyGenConfig.loadStrict(),
                CivilizationConfig.loadStrict(),
                CultureGenConfig.loadStrict(),
                PolityGenConfig.loadStrict(),
                MonumentGenConfig.loadStrict(),
                null
        );
    }

    public static Civilization generate(
            long worldSeed,
            List<Geography> regions,
            CivilizationConfig civCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            MonumentGenConfig monumentCfg
    ) {
        return generate(
                worldSeed,
                regions,
                GeographyGenConfig.loadStrict(),
                civCfg,
                cultureCfg,
                polityCfg,
                monumentCfg,
                null
        );
    }

    public static Civilization generate(
            long worldSeed,
            List<Geography> regions,
            GeographyGenConfig geoCfg,
            CivilizationConfig civCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            MonumentGenConfig monumentCfg,
            BiomeSampler biomeSampler
    ) {
        int halfWindow = Math.max(
                civCfg.settlements.cellSizeChunks * 4,
                (int) Math.ceil(civCfg.settlements.minSpacingChunks * 2.0)
        );
        BiomeSampler sampler = biomeSampler != null
                ? biomeSampler
                : ChunkFieldSampler.mockSampler(SeedUtils.getGeoSeed(worldSeed));
        return seedInitialWindow(
                worldSeed,
                sampler,
                -halfWindow,
                -halfWindow,
                halfWindow,
                halfWindow,
                geoCfg,
                civCfg,
                cultureCfg,
                polityCfg,
                monumentCfg
        );
    }

    public static Civilization seedInitialWindow(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            CivilizationConfig civCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            MonumentGenConfig monumentCfg
    ) {
        return seedInitialWindow(
                worldSeed,
                sampler,
                minChunkX,
                minChunkZ,
                maxChunkX,
                maxChunkZ,
                GeographyGenConfig.loadStrict(),
                civCfg,
                cultureCfg,
                polityCfg,
                monumentCfg
        );
    }

    /** 按无限网格窗口执行 Era 0 初始落盘（按 MacroRegion 共享原生 Culture，Polity 仍按聚落独立） */
    public static Civilization seedInitialWindow(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            GeographyGenConfig geoCfg,
            CivilizationConfig civCfg,
            CultureGenConfig cultureCfg,
            PolityGenConfig polityCfg,
            MonumentGenConfig monumentCfg
    ) {
        SettlementFieldParams params = SettlementFieldParams.fromConfig(geoCfg, civCfg);
        int pad = (int) Math.ceil(civCfg.settlements.minSpacingChunks)
                + civCfg.settlements.cellSizeChunks;

        List<SettlementPoint> seeds = SettlementEvaluator.querySettlementsInChunkBox(
                worldSeed,
                sampler,
                minChunkX - pad,
                minChunkZ - pad,
                maxChunkX + pad,
                maxChunkZ + pad,
                params
        );

        Map<String, Culture> cultureById = new LinkedHashMap<>();
        List<Culture> cultures = new ArrayList<>(seeds.size());
        List<Polity> polities = new ArrayList<>(seeds.size());
        List<Settlement> settlements = new ArrayList<>(seeds.size());

        for (SettlementPoint sp : seeds) {
            Culture culture = cultureById.computeIfAbsent(
                    sp.cultureId(),
                    cid -> {
                        long cultureSeed = SeedUtils.mix64(
                                worldSeed ^ (cid.hashCode() * 0xD1B54A32D192ED03L)
                        );
                        return CultureGenerator.generateCulture(List.of(), cultureSeed, cultureCfg);
                    }
            );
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
        return new Civilization(cultures, polities, List.of(), snapshot);
    }
}
