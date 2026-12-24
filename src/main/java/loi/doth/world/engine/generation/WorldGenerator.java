package loi.doth.world.engine.generation;

import loi.doth.world.engine.SeedUtils;
import loi.doth.world.engine.generation.WorldSpaceGenerator.GeneratedWorldSpace;
import loi.doth.world.engine.generation.config.*;
import loi.doth.world.model.data.Culture;
import loi.doth.world.model.data.Figure;
import loi.doth.world.model.data.Geography;
import loi.doth.world.model.data.HistoryArchive;
import loi.doth.world.model.data.Polity;
import loi.doth.world.model.data.WorldSpaceSnapshot;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class WorldGenerator {
    public record ConfigBundle(
            GeographyGenConfig geo,
            CultureGenConfig culture,
            PolityGenConfig polity,
            FigureGenConfig figure,
            DungeonGenConfig dungeon,
            WorldSpaceConfig worldSpace
    ) {
        public static ConfigBundle loadAllStrict() {
            return new ConfigBundle(
                    GeographyGenConfig.loadStrict(),
                    CultureGenConfig.loadStrict(),
                    PolityGenConfig.loadStrict(),
                    FigureGenConfig.loadStrict(),
                    DungeonGenConfig.loadStrict(),
                    WorldSpaceConfig.loadStrict()
            );
        }
    }

    public record WorldGenerationResult(
            HistoryArchive archive,
            WorldSpaceSnapshot spaceSnapshot
    ) {
    }

    public static HistoryArchive generateWorldHistory(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict()).archive();
    }

    public static WorldGenerationResult generateWorldHistoryWithSpace(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict());
    }

    public static WorldGenerationResult generateWorldHistoryWithSpace(
            long worldSeed,
            ConfigBundle configs
    ) {
        HistoryArchive archive = new HistoryArchive(worldSeed);

        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long cultureSeed = SeedUtils.getCultureSeed(worldSeed);
        long politySeed = SeedUtils.getPolitySeed(worldSeed);
        long figureSeed = SeedUtils.getFigureSeed(worldSeed);
        long dungeonSeed = SeedUtils.getDungeonSeed(worldSeed);

        archive.getSubSeeds().put("geo", geoSeed);
        archive.getSubSeeds().put("culture", cultureSeed);
        archive.getSubSeeds().put("polity", politySeed);
        archive.getSubSeeds().put("figure", figureSeed);
        archive.getSubSeeds().put("dungeon", dungeonSeed);

        // 1. 地理基础层（使用已预加载的配置快照）
        List<Geography> regions = GeographyGenerator.generateGeography(geoSeed, configs.geo());
        archive.getRegions().addAll(regions);

        // 2. 点状聚落播种 -> 文化 / 政权演化 -> 聚落与野外遗迹 -> 势力场边境线
        long spaceSeed = cultureSeed ^ Long.rotateLeft(politySeed, 17) ^ Long.rotateLeft(dungeonSeed, 31);
        archive.getSubSeeds().put("space", spaceSeed);

        GeneratedWorldSpace worldSpace = WorldSpaceGenerator.generate(
                spaceSeed,
                regions,
                configs.worldSpace(),
                configs.culture(),
                configs.polity(),
                configs.dungeon()
        );

        archive.getCultures().addAll(worldSpace.cultures());
        archive.getPolities().addAll(worldSpace.polities());
        archive.getDungeons().addAll(worldSpace.dungeons());

        // 3. 按政权所属文化生成人物，并关联到各自政权的历史事件
        Map<String, Culture> culturesByName = new LinkedHashMap<>();
        for (Culture culture : worldSpace.cultures()) {
            culturesByName.putIfAbsent(culture.name(), culture);
        }

        for (Polity polity : worldSpace.polities()) {
            Culture matchedCulture = resolvePolityCulture(polity, culturesByName, worldSpace.cultures());
            if (matchedCulture == null) {
                continue;
            }
            List<Figure> figures = FigureGenerator.generateFigures(polity, matchedCulture, configs.figure());
            archive.getFigures().addAll(figures);
        }

        return new WorldGenerationResult(archive, worldSpace.snapshot());
    }

    private static Culture resolvePolityCulture(
            Polity polity,
            Map<String, Culture> culturesByName,
            List<Culture> allCultures
    ) {
        Culture direct = culturesByName.get(polity.getCultureName());
        if (direct != null) {
            return direct;
        }
        return allCultures.isEmpty() ? null : allCultures.getFirst();
    }
}
