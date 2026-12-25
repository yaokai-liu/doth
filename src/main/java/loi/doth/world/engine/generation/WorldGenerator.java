package loi.doth.world.engine.generation;

import loi.doth.config.*;
import loi.doth.world.data.Evolution.EvolutionBundle;
import loi.doth.world.data.Evolution.EvolvedCulture;
import loi.doth.world.data.Evolution.EvolvedFigure;
import loi.doth.world.data.Geography;
import loi.doth.world.data.HistoryArchive;
import loi.doth.world.data.Settlement.SettlementFieldParams;
import loi.doth.world.data.WorldSpaceSnapshot.Civilization;
import loi.doth.world.data.WorldSpaceSnapshot.WorldGenerationResult;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Collections.synchronizedMap;
import static loi.doth.Doth.LOGGER;

public class WorldGenerator {

    private static final int MAX_CACHED_WINDOWS = 48;
    private static final int WINDOW_ALIGN_CHUNKS = 512;
    private static final ConcurrentHashMap<WindowCacheKey, Object> WINDOW_LOCKS = new ConcurrentHashMap<>();
    private static final Map<WindowCacheKey, InitialWindowContext> WINDOW_CACHE =
            synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<WindowCacheKey, InitialWindowContext> eldest
                        ) {
                            return size() > MAX_CACHED_WINDOWS;
                        }
                    });

    public record ConfigBundle(
            GeographyGenConfig geo,
            CultureGenConfig culture,
            PolityGenConfig polity,
            FigureGenConfig figure,
            MonumentGenConfig monument,
            CivilizationConfig civilization
    ) {
        public static ConfigBundle loadAllStrict() {
            return new ConfigBundle(
                    GeographyGenConfig.loadStrict(),
                    CultureGenConfig.loadStrict(),
                    PolityGenConfig.loadStrict(),
                    FigureGenConfig.loadStrict(),
                    MonumentGenConfig.loadStrict(),
                    CivilizationConfig.loadStrict()
            );
        }
    }

    /** 供渲染层与流式窗口演化复用的对齐窗口初始上下文 */
    public record InitialWindowContext(
            long worldSeed,
            long geoSeed,
            long monumentSeed,
            int eraCount,
            BiomeSampler sampler,
            SettlementFieldParams settlementParams,
            Civilization initialSpace,
            EvolutionBundle evolution
    ) {
    }

    public static HistoryArchive generateWorldHistory(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict()).archive();
    }

    public static WorldGenerationResult generateWorldHistoryWithSpace(long worldSeed) {
        return generateWorldHistoryWithSpace(worldSeed, ConfigBundle.loadAllStrict());
    }

    private record WindowCacheKey(
            long worldSeed,
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {}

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
        long totalStartNs = System.nanoTime();
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long monumentSeed = SeedUtils.getMonumentSeed(worldSeed);
        int eraCount = Math.max(1, configs.polity().eras);

        BiomeSampler sampler = ChunkFieldSampler.mockSampler(geoSeed);
        SettlementFieldParams params = SettlementFieldParams.fromConfig(
                configs.geo(),
                configs.civilization()
        );

        int cellSize = Math.max(16, configs.civilization().settlements.cellSizeChunks);
        int rawMargin = (int) Math.ceil((params.influenceScaleChunks() * 1.42 * 2.2) / 0.58)
                + (int) Math.ceil(configs.civilization().migration.maxOutpostDistance * 1.5)
                + 64;
        int margin = ((rawMargin + cellSize - 1) / cellSize) * cellSize;

        int align = Math.max(cellSize, WINDOW_ALIGN_CHUNKS);
        int seedMinX = Math.floorDiv(ox - margin, align) * align;
        int seedMinZ = Math.floorDiv(oz - margin, align) * align;
        int seedMaxX = (Math.floorDiv(ox + spanChunks + margin, align) + 1) * align;
        int seedMaxZ = (Math.floorDiv(oz + spanChunks + margin, align) + 1) * align;
        WindowCacheKey cacheKey = new WindowCacheKey(worldSeed, seedMinX, seedMinZ, seedMaxX, seedMaxZ);
        InitialWindowContext cached = WINDOW_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        Object keyLock = WINDOW_LOCKS.computeIfAbsent(cacheKey, k -> new Object());
        try {
            synchronized (keyLock) {
                cached = WINDOW_CACHE.get(cacheKey);
                if (cached != null) {
                    return cached;
                }

                long terrainStartNs = System.nanoTime();
                loi.doth.world.data.Geography.TerrainParams tp = TerrainSimulator.activeParams();
                int regionChunks = tp.regionChunks();
                int preTick = tp.prehistoryTicks();
                int minRx = Math.floorDiv(seedMinX, regionChunks);
                int maxRx = Math.floorDiv(seedMaxX, regionChunks);
                int minRz = Math.floorDiv(seedMinZ, regionChunks);
                int maxRz = Math.floorDiv(seedMaxZ, regionChunks);
                java.util.stream.IntStream.rangeClosed(minRz, maxRz).parallel().forEach(rz -> {
                    for (int rx = minRx; rx <= maxRx; rx++) {
                        TerrainSimulator.sampleElevationMilliAtTick(
                                geoSeed, rx * regionChunks, rz * regionChunks, preTick, tp
                        );
                    }
                });
                double terrainMs = (System.nanoTime() - terrainStartNs) / 1_000_000.0;

                long seedStartNs = System.nanoTime();
                Civilization initialSpace = CivilizationGenerator.seedInitialWindow(
                        worldSeed,
                        sampler,
                        seedMinX,
                        seedMinZ,
                        seedMaxX,
                        seedMaxZ,
                        configs.geo(),
                        configs.civilization(),
                        configs.culture(),
                        configs.polity(),
                        configs.monument()
                );
                double seedMs = (System.nanoTime() - seedStartNs) / 1_000_000.0;

                long evolveStartNs = System.nanoTime();
                EvolutionBundle evolution = WorldEvolutionEngine.evolveFromInitialSpace(
                        worldSeed,
                        sampler,
                        initialSpace,
                        eraCount,
                        params
                );
                double evolveMs = (System.nanoTime() - evolveStartNs) / 1_000_000.0;
                double totalMs = (System.nanoTime() - totalStartNs) / 1_000_000.0;

                LOGGER.info(
                        "generateInitialWindow seed={} box=[{},{}..{},{}] regions={}x{} eras={} | terrain={} ms, seed={} ms, evolve={} ms, total={} ms",
                        worldSeed,
                        seedMinX,
                        seedMinZ,
                        seedMaxX,
                        seedMaxZ,
                        maxRx - minRx + 1,
                        maxRz - minRz + 1,
                        eraCount,
                        String.format("%.1f", terrainMs),
                        String.format("%.1f", seedMs),
                        String.format("%.1f", evolveMs),
                        String.format("%.1f", totalMs)
                );

                InitialWindowContext ctx = new InitialWindowContext(
                        worldSeed,
                        geoSeed,
                        monumentSeed,
                        eraCount,
                        sampler,
                        params,
                        initialSpace,
                        evolution
                );
                WINDOW_CACHE.put(cacheKey, ctx);
                return ctx;
            }
        } finally {
            WINDOW_LOCKS.remove(cacheKey, keyLock);
        }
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
        long monumentSeed = SeedUtils.getMonumentSeed(worldSeed);

        archive.getSubSeeds().put("geo", geoSeed);
        archive.getSubSeeds().put("culture", cultureSeed);
        archive.getSubSeeds().put("polity", politySeed);
        archive.getSubSeeds().put("figure", figureSeed);
        archive.getSubSeeds().put("monument", monumentSeed);

        List<Geography> regions = GeographyGenerator.generateGeography(geoSeed, configs.geo());
        archive.getRegions().addAll(regions);

        long spaceSeed = cultureSeed ^ Long.rotateLeft(politySeed, 17) ^ Long.rotateLeft(monumentSeed, 31);
        archive.getSubSeeds().put("space", spaceSeed);

        Civilization initialSpace = CivilizationGenerator.generate(
                spaceSeed,
                regions,
                configs.civilization(),
                configs.culture(),
                configs.polity(),
                configs.monument()
        );

        BiomeSampler sampler = ChunkFieldSampler.mockSampler(geoSeed);
        SettlementFieldParams settlementParams =
                SettlementFieldParams.fromConfig(configs.civilization());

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
        archive.getMonuments().addAll(initialSpace.monuments());
        archive.getFigures().addAll(
                evolved.figures().stream()
                        .map(EvolvedFigure::figure)
                        .toList()
        );
        return new WorldGenerationResult(archive, initialSpace.snapshot());
    }

    public static void clearWindowCache() {
        WINDOW_CACHE.clear();
        WorldEvolutionEngine.clearRoadCache();
        TerrainSimulator.clearCache();
    }

    public static void clearWindowCache(long worldSeed) {
        synchronized (WINDOW_CACHE) {
            WINDOW_CACHE.keySet().removeIf(k -> k.worldSeed() == worldSeed);
        }
        WorldEvolutionEngine.clearRoadCache();
        TerrainSimulator.clearCache();
    }
}
