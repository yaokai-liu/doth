package loi.doth.world.engine.generation;

import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.data.Settlement.SettlementFieldParams;
import loi.doth.world.data.Evolution.EvolvedCulture;
import loi.doth.world.data.Evolution.EvolvedFigure;
import loi.doth.world.data.Evolution.EvolutionBundle;
import loi.doth.world.data.WorldSpaceSnapshot.GeneratedWorldSpace;
import loi.doth.world.data.WorldSpaceSnapshot.WorldGenerationResult;
import loi.doth.world.engine.generation.config.*;
import loi.doth.world.data.Geography;
import loi.doth.world.data.HistoryArchive;

import java.util.List;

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

    /** 供渲染层与流式窗口演化复用的对齐窗口初始上下文 */
    public record InitialWindowContext(
            long worldSeed,
            long geoSeed,
            long dungeonSeed,
            int eraCount,
            BiomeSampler sampler,
            SettlementFieldParams settlementParams,
            GeneratedWorldSpace initialSpace
    ) {
    }

    public static HistoryArchive generateWorldHistory(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict()).archive();
    }

    public static WorldGenerationResult generateWorldHistoryWithSpace(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict());
    }

    public static InitialWindowContext generateInitialWindow(
            long worldSeed,
            int ox,
            int oz,
            int spanChunks
    ) {
        return generateInitialWindow(worldSeed, ox, oz, spanChunks, ConfigBundle.loadAllStrict());
    }

    public static InitialWindowContext generateInitialWindow(
            long worldSeed,
            int ox,
            int oz,
            int spanChunks,
            ConfigBundle configs
    ) {
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long dungeonSeed = SeedUtils.getDungeonSeed(worldSeed);
        int eraCount = Math.max(1, configs.polity().eras);

        BiomeSampler sampler = ChunkFieldSampler.mockSampler(geoSeed);
        SettlementFieldParams params = SettlementFieldParams.fromConfig(configs.worldSpace());

        int cellSize = Math.max(16, configs.worldSpace().settlements.cellSizeChunks);
        int rawMargin = (int) Math.ceil((params.influenceScaleChunks() * 1.42 * 2.2) / 0.58)
                + (int) Math.ceil(configs.worldSpace().migration.maxOutpostDistance * 3.0)
                + 256;
        int margin = ((rawMargin + cellSize - 1) / cellSize) * cellSize;

        int seedMinX = Math.floorDiv(ox - margin, cellSize) * cellSize;
        int seedMinZ = Math.floorDiv(oz - margin, cellSize) * cellSize;
        int seedMaxX = (Math.floorDiv(ox + spanChunks + margin, cellSize) + 1) * cellSize;
        int seedMaxZ = (Math.floorDiv(oz + spanChunks + margin, cellSize) + 1) * cellSize;

        GeneratedWorldSpace initialSpace = WorldSpaceGenerator.seedInitialWindow(
                worldSeed,
                sampler,
                seedMinX,
                seedMinZ,
                seedMaxX,
                seedMaxZ,
                configs.worldSpace(),
                configs.culture(),
                configs.polity(),
                configs.dungeon()
        );
        return new InitialWindowContext(
                worldSeed,
                geoSeed,
                dungeonSeed,
                eraCount,
                sampler,
                params,
                initialSpace
        );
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

        List<Geography> regions = GeographyGenerator.generateGeography(geoSeed, configs.geo());
        archive.getRegions().addAll(regions);

        long spaceSeed = cultureSeed ^ Long.rotateLeft(politySeed, 17) ^ Long.rotateLeft(dungeonSeed, 31);
        archive.getSubSeeds().put("space", spaceSeed);

        GeneratedWorldSpace initialSpace = WorldSpaceGenerator.generate(
                spaceSeed,
                regions,
                configs.worldSpace(),
                configs.culture(),
                configs.polity(),
                configs.dungeon()
        );

        BiomeSampler sampler = ChunkFieldSampler.mockSampler(geoSeed);
        SettlementFieldParams settlementParams =
                SettlementFieldParams.fromConfig(configs.worldSpace());

        EvolutionBundle evolved = WorldEvolutionEngine.evolveFromInitialSpace(
                worldSeed,
                sampler,
                initialSpace,
                configs.polity().eras,
                settlementParams
        );

        archive.getCultures().addAll(
                evolved.culturesById().values().stream()
                        .map(EvolvedCulture::culture)
                        .toList()
        );
        archive.getPolities().addAll(initialSpace.polities());
        archive.getDungeons().addAll(initialSpace.dungeons());
        archive.getFigures().addAll(
                evolved.figures().stream()
                        .map(EvolvedFigure::figure)
                        .toList()
        );
        return new WorldGenerationResult(archive, initialSpace.snapshot());
    }
}
