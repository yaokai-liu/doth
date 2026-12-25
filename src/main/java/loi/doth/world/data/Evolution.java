package loi.doth.world.data;

import loi.doth.config.WorldScaleConstants;
import loi.doth.world.data.Civilization.PolityState;
import loi.doth.world.data.Civilization.SettlementSnapshot;
import loi.doth.world.data.Culture.CultureState;
import loi.doth.world.data.Terrain.GeoAnomaly;

import java.util.List;
import java.util.Map;

public final class Evolution {

    private Evolution() {
    }

    public record RoadNode(
            String settlementId,
            String polityId,
            double chunkX,
            double chunkZ,
            long resourceMask,
            double scaleFactor
    ) {
    }

    public record RoadPoint(double chunkX, double chunkZ) {
    }

    public record RoadSegment(
            String roadId,
            String fromSettlementId,
            String toSettlementId,
            String fromPolityId,
            String toPolityId,
            List<RoadPoint> waypoints,
            int builtStep,
            boolean crossPolity,
            double volume,
            double lengthChunks
    ) {
        public String formattedLength() {
            return WorldScaleConstants.formatGameLength(lengthChunks);
        }
    }

    public record ChronicleEntry(
            int step,
            int year,
            String category,
            String subjectId,
            String description
    ) {
    }

    public record EvolutionResult(
            int simulatedSteps,
            int simulatedYears,
            List<SettlementSnapshot> finalSettlements,
            Map<String, PolityState> polities,
            Map<String, CultureState> cultures,
            List<RoadSegment> finalRoads,
            List<GeoAnomaly> anomalies,
            List<ChronicleEntry> chronicles
    ) {
    }
}
