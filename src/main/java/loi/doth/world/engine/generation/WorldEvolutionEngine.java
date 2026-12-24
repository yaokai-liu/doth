package loi.doth.world.engine.generation;

import loi.doth.world.data.Culture;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeSampler;
import loi.doth.world.data.WorldSpaceSnapshot.GeneratedWorldSpace;
import loi.doth.world.data.WorldSpaceSnapshot.Settlement;
import loi.doth.world.engine.generation.config.*;
import loi.doth.world.data.Settlement.*;
import loi.doth.world.data.Evolution.*;
import loi.doth.world.data.Road.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorldEvolutionEngine {

    private WorldEvolutionEngine() {
    }

    /** 基于 WorldGenerator 落盘的初始窗口状态依次执行 Settlement 与 Road 演化 */
    public static EvolutionBundle evolveFromInitialSpace(
            long worldSeed,
            BiomeSampler sampler,
            GeneratedWorldSpace initialSpace,
            int eraCount,
            SettlementFieldParams params
    ) {
        int safeEras = Math.max(1, eraCount);
        EvolutionConfig ecoCfg = EvolutionConfig.loadStrict();
        CultureGenConfig cultureCfg = CultureGenConfig.loadStrict();
        FigureGenConfig figureCfg = FigureGenConfig.loadStrict();

        Map<String, EvolvedCulture> seedCultures = new LinkedHashMap<>();
        for (Culture c : initialSpace.cultures()) {
            seedCultures.putIfAbsent(c.name(), new EvolvedCulture(c.name(), null, 0, c));
        }

        List<SettlementPoint> initialPoints = new ArrayList<>();
        for (Settlement s : initialSpace.snapshot().settlements()) {
            if (!s.active()) {
                continue;
            }
            int cx = (int) Math.floor(s.x());
            int cz = (int) Math.floor(s.y());
            BiomeBand biome = sampler.sampleChunk(cx, cz);
            long pointSeed = SeedUtils.mix64(
                    worldSeed ^ (s.settlementId().hashCode() * 0x9E3779B97F4A7C15L)
            );
            initialPoints.add(new SettlementPoint(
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
            ));
        }

        List<RoadSegment> baseRoads = RoadEvolutionEngine.buildBaseRoadNetwork(
                worldSeed, sampler, initialPoints, ecoCfg
        );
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

        List<RoadSegment> baseRoads = RoadEvolutionEngine.buildBaseRoadNetwork(
                worldSeed, sampler, points, ecoCfg
        );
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
}
