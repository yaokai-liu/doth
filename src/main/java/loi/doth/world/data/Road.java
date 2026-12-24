package loi.doth.world.data;

import java.util.List;

public final class Road {

    private Road() {
    }

    /** 道路折线路径点 */
    public record RoadPoint(double x, double z) {
    }

    /** 绕过特殊群系后的折线道路（含贸易量权重） */
    public record RoadSegment(
            String roadId,
            String fromSettlementId,
            String toSettlementId,
            String fromPolityId,
            String toPolityId,
            List<RoadPoint> waypoints,
            int builtEra,
            boolean crossPolity,
            double tradeVolume
    ) {
    }
}
