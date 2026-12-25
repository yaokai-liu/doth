package loi.doth.world.data;

import java.util.List;

public final class Civilization {

    private Civilization() {
    }

    public enum PolityTier {
        SETTLEMENT,
        CITY_STATE,
        STATE,
        LEAGUE
    }

    public enum MagicTier {
        NONE,
        DEMON_SUMMON,
        GOD_DEMON
    }

    public record SettlementSnapshot(
            String settlementId,
            String displayName,
            String ipaName,
            String polityId,
            String cultureId,
            double chunkX,
            double chunkZ,
            long resourceMask,
            double population,
            double techLevel,
            double magicLevel,
            MagicTier magicTier,
            boolean alive
    ) {
    }

    public record PolityState(
            String polityId,
            String cultureId,
            PolityTier tier,
            double influenceRadiusChunks,
            int activeSettlementCount,
            List<String> leagueMembers
    ) {
    }

    public record SettlementSite(
            int baseChunkX,
            int baseChunkZ,
            double score,
            long resourceMask,
            Terrain.BiomeBand centerBiome,
            int centerElevMilli,
            long tieSeed,
            boolean maritimeTribe
    ) {
        public SettlementSite(
                int baseChunkX,
                int baseChunkZ,
                double score,
                long resourceMask,
                Terrain.BiomeBand centerBiome,
                int centerElevMilli,
                long tieSeed
        ) {
            this(baseChunkX, baseChunkZ, score, resourceMask, centerBiome, centerElevMilli, tieSeed, false);
        }

        public double centerX() {
            return baseChunkX + 1.0;
        }

        public double centerZ() {
            return baseChunkZ + 1.0;
        }

        public boolean overlapsCenter(SettlementSite other) {
            return Math.abs(this.baseChunkX - other.baseChunkX) < 2
                    && Math.abs(this.baseChunkZ - other.baseChunkZ) < 2;
        }
    }

    public record InitialSettlementRecord(
            String settlementId,
            String displayName,
            String ipaName,
            String polityId,
            String cultureId,
            Culture.AccentProfile localAccent,
            SettlementSite site
    ) {
    }

    public record SeedSettlement(
            String settlementId,
            String displayName,
            String ipaName,
            String polityId,
            String cultureId,
            SettlementSite site,
            long seed
    ) {
    }
}
