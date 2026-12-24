package loi.doth.history.engine.generation;

import loi.doth.history.engine.SeedUtils;
import loi.doth.history.model.data.*;
import java.util.List;

public class WorldGenerator {
    public static HistoryArchive generateWorldHistory(long worldSeed) {
        HistoryArchive archive = new HistoryArchive(worldSeed);

        // 1. Geography (基础层)
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        archive.getSubSeeds().put("geo", geoSeed);
        List<Geography> regions = GeographyGenerator.generateGeography(geoSeed);
        archive.getRegions().addAll(regions);

        // 2. Culture (依赖于地理环境)
        long cultureSeed = SeedUtils.getCultureSeed(worldSeed);
        archive.getSubSeeds().put("culture", cultureSeed);
        Culture culture = CultureGenerator.generateCulture(regions, cultureSeed);
        archive.getCultures().add(culture);
        
        // 3. Polity (依赖于地理与文化)
        long politySeed = SeedUtils.getPolitySeed(worldSeed);
        archive.getSubSeeds().put("polity", politySeed);
        Polity polity = PolityGenerator.generatePolity(politySeed, regions, culture);
        archive.getPolities().add(polity);

        // 4. Figures (依赖于国家与文化)
        long figureSeed = SeedUtils.getFigureSeed(worldSeed);
        archive.getSubSeeds().put("figure", figureSeed);
        List<Figure> figures = FigureGenerator.generateFigures(polity, culture);
        archive.getFigures().addAll(figures);

        // 5. Dungeons (依赖于国家、文化与地理)
        long dungeonSeed = SeedUtils.getDungeonSeed(worldSeed);
        archive.getSubSeeds().put("dungeon", dungeonSeed);
        List<Dungeon> dungeons = DungeonGenerator.generateDungeons(dungeonSeed, polity);
        archive.getDungeons().addAll(dungeons);
        
        return archive;
    }
}