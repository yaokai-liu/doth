package loi.doth.world.engine.generation;

import loi.doth.config.CultureGenConfig;
import loi.doth.config.EvolutionConfig;
import loi.doth.config.FigureGenConfig;
import loi.doth.world.data.Culture;
import loi.doth.world.data.Evolution.*;
import loi.doth.world.data.Road.*;
import loi.doth.world.data.Settlement.*;
import loi.doth.world.data.WorldSpaceSnapshot.Civilization;
import loi.doth.world.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static loi.doth.Doth.LOGGER;

public final class WorldEvolutionEngine {

    private WorldEvolutionEngine() {
    }

    /** 基于 WorldGenerator 落盘的初始窗口状态依次执行 Settlement 与 Road 演化 */
    public static EvolutionBundle evolveFromInitialSpace(
            long worldSeed,
            BiomeSampler sampler,
            Civilization initialSpace,
            int eraCount,
            SettlementFieldParams params
    ) {
        return evolveFromInitialSpace(
                worldSeed,
                sampler,
                initialSpace,
                eraCount,
                params,
                EvolutionConfig.loadStrict(),
                CultureGenConfig.loadStrict(),
                FigureGenConfig.loadStrict()
        );
    }

    public static EvolutionBundle evolveFromInitialSpace(
            long worldSeed,
            BiomeSampler sampler,
            Civilization initialSpace,
            int eraCount,
            SettlementFieldParams params,
            EvolutionConfig ecoCfg,
            CultureGenConfig cultureCfg,
            FigureGenConfig figureCfg
    ) {
        int safeEras = Math.max(1, eraCount);
        List<Settlement> rawSettlements = initialSpace.snapshot().settlements();
        List<Culture> rawCultures = initialSpace.cultures();

        Map<String, EvolvedCulture> seedCultures = new LinkedHashMap<>(rawCultures.size() * 2);
        boolean alignedByIndex = rawCultures.size() == rawSettlements.size();
        for (int i = 0; i < rawCultures.size(); i++) {
            Culture c = rawCultures.get(i);
            String cultureKey = alignedByIndex ? rawSettlements.get(i).cultureId() : c.name();
            seedCultures.putIfAbsent(cultureKey, new EvolvedCulture(cultureKey, null, 0, c));
        }

        List<Settlement> activeSettlements = rawSettlements.stream()
                .filter(Settlement::active)
                .toList();
        SettlementPoint[] pointBuffer = new SettlementPoint[activeSettlements.size()];
        IntStream.range(0, activeSettlements.size()).parallel().forEach(i -> {
            Settlement s = activeSettlements.get(i);
            int cx = (int) Math.floor(s.x());
            int cz = (int) Math.floor(s.y());
            BiomeBand biome = sampler.sampleChunk(cx, cz);
            long pointSeed = SeedUtils.mix64(
                    worldSeed ^ (s.settlementId().hashCode() * 0x9E3779B97F4A7C15L)
            );
            pointBuffer[i] = new SettlementPoint(
                    s.settlementId(),
                    s.ownerPolityId(),
                    s.cultureId(),
                    cx,
                    cz,
                    s.x(),
                    s.y(),
                    biome,
                    biome.preferredStyle(),
                    pointSeed
            );
        });
        List<SettlementPoint> initialPoints = List.of(pointBuffer);

        List<RoadSegment> baseRoads = List.of();
        long settlementStartNs = System.nanoTime();
        SettlementEvolutionResult settled = SettlementEvolutionEngine.evolveAllLineages(
                worldSeed,
                sampler,
                initialPoints,
                seedCultures,
                baseRoads,
                safeEras,
                false,
                params,
                ecoCfg,
                cultureCfg,
                figureCfg
        );
        double settlementMs = (System.nanoTime() - settlementStartNs) / 1_000_000.0;

        LOGGER.info(
                "evolveFromInitialSpace seed={} origins={} lifecycles={} eras={} | settlement={} ms, road=0.0 ms (lazy)",
                worldSeed,
                initialPoints.size(),
                settled.lifecycles().size(),
                safeEras,
                String.format("%.1f", settlementMs)
        );

        return new EvolutionBundle(
                settled.lifecycles(),
                settled.culturesById(),
                settled.figures(),
                baseRoads,
                Map.of()
        );
    }

    /** 按区块窗口直接执行 Settlement 与 Road 演化 */
    public static EvolutionBundle evolveWindow(
            long worldSeed,
            BiomeSampler sampler,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            int eraCount,
            SettlementFieldParams params
    ) {
        int safeEras = Math.max(1, eraCount);
        int driftPad = 96;
        EvolutionConfig ecoCfg = EvolutionConfig.loadStrict();
        CultureGenConfig cultureCfg = CultureGenConfig.loadStrict();
        FigureGenConfig figureCfg = FigureGenConfig.loadStrict();

        List<SettlementPoint> points = SettlementEvaluator.querySettlementsInChunkBox(
                worldSeed,
                sampler,
                minChunkX - driftPad,
                minChunkZ - driftPad,
                maxChunkX + driftPad,
                maxChunkZ + driftPad,
                params
        );

        List<RoadSegment> baseRoads = List.of();
        SettlementEvolutionResult settled = SettlementEvolutionEngine.evolveAllLineages(
                worldSeed,
                sampler,
                points,
                null,
                baseRoads,
                safeEras,
                true,
                params,
                ecoCfg,
                cultureCfg,
                figureCfg
        );
        Map<Integer, List<RoadSegment>> roadsByEra = RoadEvolutionEngine.buildRoadsByEra(
                worldSeed, sampler, settled.lifecycles(), safeEras, ecoCfg
        );
        List<RoadSegment> latestRoads = roadsByEra.getOrDefault(safeEras - 1, baseRoads);
        return new EvolutionBundle(
                settled.lifecycles(),
                settled.culturesById(),
                settled.figures(),
                latestRoads,
                roadsByEra
        );
    }

    public static ChunkEraState sampleEraStateAtChunk(
            long geoSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> nearbyLifecycles,
            int chunkX,
            int chunkZ,
            int era,
            SettlementFieldParams params
    ) {
        return SettlementEvolutionEngine.sampleEraStateAtChunk(
                geoSeed, sampler, nearbyLifecycles, chunkX, chunkZ, era, params
        );
    }

    public static List<RoadSegment> sampleRoadsAtEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int era
    ) {
        return sampleRoadsAtEra(worldSeed, sampler, lifecycles, era, EvolutionConfig.loadStrict());
    }

    public static List<RoadSegment> sampleRoadsAtEra(
            long worldSeed,
            BiomeSampler sampler,
            List<SettlementLifecycle> lifecycles,
            int era,
            EvolutionConfig ecoCfg
    ) {
        return RoadEvolutionEngine.getOrBuildRoadsAtEra(worldSeed, sampler, lifecycles, era, ecoCfg);
    }

    public static void clearRoadCache() {
        RoadEvolutionEngine.clearLazyRoadCache();
    }
}
