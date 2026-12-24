package loi.doth.world.model.data;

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
}
