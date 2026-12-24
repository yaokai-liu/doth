package loi.doth.world.data;

import loi.doth.world.engine.generation.ChunkFieldSampler;

import java.util.List;

public record WorldSpaceSnapshot(
        double worldExtent,
        TerritoryField territoryField,
        List<Settlement> settlements,
        List<SiteAnchor> dungeonAnchors,
        List<BorderSegment> borders
) {
    public record TerritoryField(
            int resolution,
            List<String> polityIds,
            List<String> cultureIds,
            List<Float> influences
    ) {
    }

    public record Settlement(
            String settlementId,
            String regionId,
            double x,
            double y,
            String cultureId,
            String ownerPolityId,
            boolean active
    ) {
    }

    public record SiteAnchor(
            String dungeonSiteId,
            String kind,
            double x,
            double y,
            String sourceEventId
    ) {
    }

    public record BorderSegment(
            String borderType,
            double x1,
            double y1,
            double x2,
            double y2,
            String sideA,
            String sideB
    ) {
    }

    public record GeneratedWorldSpace(
            List<Culture> cultures,
            List<Polity> polities,
            List<Dungeon> dungeons,
            WorldSpaceSnapshot snapshot
    ) {
    }

    /** 地质模拟检查点烘焙快照 */
    public record BakedTerrainSnapshot(
            ChunkFieldSampler.BiomeBand[] biomes,
            short[] elevationsMilli
    ) {
    }

    /** 供渲染层与流式窗口演化复用的对齐窗口初始上下文 */
    public record InitialWindowContext(
            long worldSeed,
            long geoSeed,
            long dungeonSeed,
            int eraCount,
            ChunkFieldSampler.BiomeSampler sampler,
            loi.doth.world.data.Settlement.SettlementFieldParams settlementParams,
            GeneratedWorldSpace initialSpace
    ) {
    }

    /** 完整世界生成结果 */
    public record WorldGenerationResult(
            HistoryArchive archive,
            WorldSpaceSnapshot spaceSnapshot
    ) {
    }

}
