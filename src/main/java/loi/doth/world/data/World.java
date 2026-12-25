package loi.doth.world.data;

import loi.doth.config.WorldScaleConstants;
import loi.doth.world.data.Civilization.InitialSettlementRecord;
import loi.doth.world.data.Culture.CultureArchetype;
import loi.doth.world.data.Evolution.EvolutionResult;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.AreaLookup;
import loi.doth.world.data.Terrain.GeoAnomaly;
import loi.doth.world.data.Terrain.SampledCell;

import java.util.List;
import java.util.Map;

public final class World {

    public static final double CREATION_TICKS_PER_CIV_STEP = 1e-4;

    private World() {
    }

    public record GeneratedWorld(
            long worldSeed,
            long geoSeed,
            int creationTicks,
            double creationYears,
            int civilizationSteps,
            int civilizationYears,
            int minAreaX,
            int minAreaZ,
            int maxAreaX,
            int maxAreaZ,
            Map<String, CultureArchetype> initialCultures,
            List<InitialSettlementRecord> initialSettlements,
            EvolutionResult evolution,
            AreaLookup areaLookup
    ) {
        /** 调试日志摘要：内部使用 area/local/region/landy 尺度 */
        public String debugSummary() {
            double spanX = (maxAreaX - minAreaX + 1) * (double) WorldScaleConstants.AREA_CHUNKS;
            double spanZ = (maxAreaZ - minAreaZ + 1) * (double) WorldScaleConstants.AREA_CHUNKS;
            return "seed=" + worldSeed
                    + ", span=" + WorldScaleConstants.formatDebugLength(spanX)
                    + "x" + WorldScaleConstants.formatDebugLength(spanZ)
                    + ", creationTicks=" + creationTicks
                    + ", civYears=" + civilizationYears
                    + ", initialSites=" + initialSettlements.size()
                    + ", anomalies=" + evolution.anomalies().size();
        }

        /** 按 Chunk 坐标与文明步（10 年/轮）采样群系与叠加 GeoAnomaly 后的高程 */
        public SampledCell sampleCellAtStep(int chunkX, int chunkZ, int step) {
            int clampedStep = Math.max(0, step);
            double geoTime = creationTicks + clampedStep * CREATION_TICKS_PER_CIV_STEP;
            int ax = Math.floorDiv(chunkX, WorldScaleConstants.AREA_CHUNKS);
            int az = Math.floorDiv(chunkZ, WorldScaleConstants.AREA_CHUNKS);
            AreaField area = areaLookup.getOrCompute(geoSeed, ax, az, geoTime);
            int lx = Math.floorMod(chunkX, WorldScaleConstants.AREA_CHUNKS);
            int lz = Math.floorMod(chunkZ, WorldScaleConstants.AREA_CHUNKS);
            int cellIdx = area.index(lx, lz);

            int biomeOrd = area.biomeOrdinals()[cellIdx] & 0xFF;
            int elev = area.elevMilli()[cellIdx];
            for (GeoAnomaly anomaly : evolution.anomalies()) {
                double w = anomaly.weightAt(chunkX, chunkZ, clampedStep);
                if (w > 0.0) {
                    elev += (int) Math.round(anomaly.elevDeltaMilli() * w);
                }
            }
            return new SampledCell(biomeOrd, Math.clamp(elev, -1000, 1200));
        }
    }
}
