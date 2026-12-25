package loi.doth.world.engine.generation;

import loi.doth.config.TerrainConfig;
import loi.doth.world.data.Civilization.InitialSettlementRecord;
import loi.doth.world.data.Civilization.MagicTier;
import loi.doth.world.data.Civilization.PolityState;
import loi.doth.world.data.Civilization.PolityTier;
import loi.doth.world.data.Civilization.SeedSettlement;
import loi.doth.world.data.Civilization.SettlementSite;
import loi.doth.world.data.Civilization.SettlementSnapshot;
import loi.doth.world.data.Culture.AccentProfile;
import loi.doth.world.data.Culture.CultureArchetype;
import loi.doth.world.data.Culture.CulturePhonology;
import loi.doth.world.data.Culture.CultureTier;
import loi.doth.world.data.Culture.CultureState;
import loi.doth.world.data.Culture.GeneratedWord;
import loi.doth.world.data.Culture.StyleGroup;
import loi.doth.world.data.Evolution.EvolutionResult;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.SampledCell;
import loi.doth.world.data.World.GeneratedWorld;
import loi.doth.config.WorldScaleConstants;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorldGenerator {

    private WorldGenerator() {
    }

    /**
     * 默认入口（era = 0 / year = 0）：仅执行创世地形预热、单轮选址（A 预选 + B 更正）与命名，不执行文明演化。
     */
    public static GeneratedWorld generate(
            long worldSeed,
            int minAreaX,
            int minAreaZ,
            int maxAreaX,
            int maxAreaZ
    ) {
        return generate(worldSeed, minAreaX, minAreaZ, maxAreaX, maxAreaZ, 0);
    }

    /**
     * 唯一对外生成入口：
     * - era == 0 (year == 0)：只保留开局选址与初始文化/聚落，绝不执行文明演化；
     * - era >= 1：从 step = 1 独立推进到目标 era（每轮 10 年，地形同步按 1e-4 创世轮/轮推进）。
     */
    public static GeneratedWorld generate(
            long worldSeed,
            int minAreaX,
            int minAreaZ,
            int maxAreaX,
            int maxAreaZ,
            int era
    ) {
        int ax0 = Math.min(minAreaX, maxAreaX);
        int ax1 = Math.max(minAreaX, maxAreaX);
        int az0 = Math.min(minAreaZ, maxAreaZ);
        int az1 = Math.max(minAreaZ, maxAreaZ);
        int safeEra = Math.max(0, era);

        long geoSeed = deriveSubSeed(worldSeed, 0x6A09E667F3BCC908L);
        TerrainConfig terrainCfg = TerrainSimulator.terrainConfig();
        int creationTicks = terrainCfg.creationTicks;

        // 阶段 1 & 2：预热创世板块与两遍资源，并执行唯一一轮选址（内部固定 A 预选 + B 更正）
        List<SettlementSite> selectedSites = SettlementEvaluator.selectInitialSites(
                worldSeed,
                geoSeed,
                ax0,
                az0,
                ax1,
                az1
        );

        Map<String, CultureArchetype> initialCultures = new LinkedHashMap<>();
        List<InitialSettlementRecord> initialRecords = new ArrayList<>(selectedSites.size());
        List<SeedSettlement> evolutionSeeds = new ArrayList<>(selectedSites.size());

        for (SettlementSite site : selectedSites) {
            int cx = site.baseChunkX() + 1;
            int cz = site.baseChunkZ() + 1;
            int localX = Math.floorDiv(cx, WorldScaleConstants.LOCAL_CHUNKS);
            int localZ = Math.floorDiv(cz, WorldScaleConstants.LOCAL_CHUNKS);
            StyleGroup styleGroup = site.maritimeTribe()
                    ? StyleGroup.MARITIME
                    : PhonologyGenerator.styleOf(site.centerBiome());
            String cultureId = "CUL_" + localX + "_" + localZ + "_" + styleGroup.name();

            AccentProfile siteAccent = PhonologyGenerator.sampleAccentFromTerrain(
                    geoSeed,
                    creationTicks,
                    cx,
                    cz
            );

            CultureArchetype culture = initialCultures.computeIfAbsent(cultureId, cid -> {
                long cSeed = deriveSubSeed(worldSeed, cid.hashCode() * 0xD1B54A32D192ED03L);
                CulturePhonology phonology = PhonologyGenerator.createPhonology(
                        cSeed,
                        styleGroup,
                        siteAccent
                );
                int nameSyllables = 2 + Math.floorMod((int) cSeed, 2);
                GeneratedWord cWord = PhonologyGenerator.generateWord(phonology, cSeed, nameSyllables);
                return new CultureArchetype(
                        cid,
                        cWord.latin(),
                        cWord.ipa(),
                        styleGroup,
                        site.centerBiome(),
                        siteAccent,
                        phonology,
                        cSeed
                );
            });

            long siteSeed = deriveSubSeed(
                    worldSeed,
                    (site.baseChunkX() * 0x9E3779B97F4A7C15L)
                            ^ (site.baseChunkZ() * 0xBF58476D1CE4E5B9L)
            );
            CulturePhonology localPhonology = PhonologyGenerator.createPhonology(
                    culture.cultureSeed() ^ (siteSeed & 0xFFFFL),
                    culture.styleGroup(),
                    siteAccent
            );
            GeneratedWord siteWord = PhonologyGenerator.generateWord(
                    localPhonology,
                    culture.cultureSeed() ^ siteSeed,
                    2
            );
            String suffix = site.baseChunkX() + "_" + site.baseChunkZ();
            String settlementId = "ST_" + suffix;
            String polityId = "polity_" + suffix;

            initialRecords.add(new InitialSettlementRecord(
                    settlementId,
                    siteWord.latin(),
                    siteWord.ipa(),
                    polityId,
                    cultureId,
                    siteAccent,
                    site
            ));
            evolutionSeeds.add(new SeedSettlement(
                    settlementId,
                    siteWord.latin(),
                    siteWord.ipa(),
                    polityId,
                    cultureId,
                    site,
                    siteSeed
            ));
        }

        EvolutionResult evolution;
        if (safeEra == 0) {
            // era == 0 (year == 0)：只保留开局选址播种态，不执行文明演化
            List<SettlementSnapshot> initialSnapshots = new ArrayList<>(evolutionSeeds.size());
            Map<String, PolityState> initialPolities = new LinkedHashMap<>();
            Map<String, CultureState> initialCultureStates = new LinkedHashMap<>();

            for (SeedSettlement s : evolutionSeeds) {
                initialSnapshots.add(new SettlementSnapshot(
                        s.settlementId(),
                        s.displayName(),
                        s.ipaName(),
                        s.polityId(),
                        s.cultureId(),
                        s.site().centerX(),
                        s.site().centerZ(),
                        s.site().resourceMask(),
                        120.0,
                        0.0,
                        0.0,
                        MagicTier.NONE,
                        true
                ));
                initialPolities.putIfAbsent(s.polityId(), new PolityState(
                        s.polityId(),
                        s.cultureId(),
                        PolityTier.SETTLEMENT,
                        WorldScaleConstants.MEAN_CITY_STATE_RADIUS_CHUNKS,
                        1,
                        List.of()
                ));
            }
            for (CultureArchetype ca : initialCultures.values()) {
                initialCultureStates.put(ca.cultureId(), new CultureState(
                        ca.cultureId(),
                        ca.displayName(),
                        ca.ipaName(),
                        CultureTier.LOCAL_CULTURE,
                        0,
                        ca.phonology()
                ));
            }
            evolution = new EvolutionResult(
                    0,
                    0,
                    initialSnapshots,
                    initialPolities,
                    initialCultureStates,
                    List.of(),
                    List.of(),
                    List.of()
            );
        } else {
            Map<String, CulturePhonology> seedPhonologies = new LinkedHashMap<>(initialCultures.size());
            Map<String, String> seedCultureNames = new LinkedHashMap<>(initialCultures.size());
            for (CultureArchetype ca : initialCultures.values()) {
                seedPhonologies.put(ca.cultureId(), ca.phonology());
                seedCultureNames.put(ca.cultureId(), ca.displayName());
            }
            evolution = SettlementEvolutionEngine.evolveToEra(
                    worldSeed,
                    geoSeed,
                    creationTicks,
                    safeEra,
                    evolutionSeeds,
                    seedPhonologies,
                    seedCultureNames
            );
        }

        return new GeneratedWorld(
                worldSeed,
                geoSeed,
                creationTicks,
                creationTicks * TerrainSimulator.YEARS_PER_CREATION_TICK,
                evolution.simulatedSteps(),
                evolution.simulatedYears(),
                ax0,
                az0,
                ax1,
                az1,
                initialCultures,
                initialRecords,
                evolution,
                TerrainSimulator::getOrComputeArea
        );
    }

    /** 以 Chunk 坐标盒调用的便捷入口（默认 era = 0） */
    public static GeneratedWorld generateForChunkBox(
            long worldSeed,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ
    ) {
        return generateForChunkBox(worldSeed, minChunkX, minChunkZ, maxChunkX, maxChunkZ, 0);
    }

    /** 以 Chunk 坐标盒与目标 era 调用的入口 */
    public static GeneratedWorld generateForChunkBox(
            long worldSeed,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            int era
    ) {
        int areaSize = WorldScaleConstants.AREA_CHUNKS;
        return generate(
                worldSeed,
                Math.floorDiv(Math.min(minChunkX, maxChunkX), areaSize),
                Math.floorDiv(Math.min(minChunkZ, maxChunkZ), areaSize),
                Math.floorDiv(Math.max(minChunkX, maxChunkX), areaSize),
                Math.floorDiv(Math.max(minChunkZ, maxChunkZ), areaSize),
                era
        );
    }

    /** 纯地形快速采样入口：跳过聚落选址与文明演化 */
    public static SampledCell sampleTerrainCell(long worldSeed, int chunkX, int chunkZ, int step) {
        long geoSeed = deriveSubSeed(worldSeed, 0x6A09E667F3BCC908L);
        int creationTicks = TerrainSimulator.terrainParams().creationTicks();
        double geoTime = creationTicks + Math.max(0, step) * TerrainSimulator.CREATION_TICKS_PER_CIV_STEP;
        int ax = Math.floorDiv(chunkX, WorldScaleConstants.AREA_CHUNKS);
        int az = Math.floorDiv(chunkZ, WorldScaleConstants.AREA_CHUNKS);
        AreaField area = TerrainSimulator.getOrComputeArea(geoSeed, ax, az, geoTime);
        int lx = Math.floorMod(chunkX, WorldScaleConstants.AREA_CHUNKS);
        int lz = Math.floorMod(chunkZ, WorldScaleConstants.AREA_CHUNKS);
        int idx = area.index(lx, lz);
        return new SampledCell(area.biomeOrdinals()[idx] & 0xFF, area.elevMilli()[idx]);
    }

    /** 热重载全部配置并清空地形与道路缓存 */
    public static void reloadAll() {
        TerrainSimulator.reloadConfigs();
        SettlementEvaluator.reloadConfig();
        RoadEvolutionEngine.clearCache();
    }

    /**
     * 为指定种子定位出生 Chunk（优先落在 0 <= elevMilli <= 120 的低地/近岸带）。
     */
    public static int[] findSpawnChunk(long worldSeed) {
        long geoSeed = deriveSubSeed(worldSeed, 0x6A09E667F3BCC908L);
        int creationTicks = TerrainSimulator.terrainParams().creationTicks();
        double baseAngle = (((mix64(worldSeed ^ 0x59A01L) >>> 11) * (1.0 / (1L << 53)))) * Math.PI * 2.0;
        int stride = WorldScaleConstants.LOCAL_CHUNKS; // 1024 Chunk
        int maxSteps = 256;

        int fallbackX = 0;
        int fallbackZ = 0;
        boolean hasLandFallback = false;

        for (int step = 0; step <= maxSteps; step++) {
            double angle = baseAngle + step * 0.35;
            double radius = step * (double) stride;
            int cx = (int) Math.round(Math.cos(angle) * radius);
            int cz = (int) Math.round(Math.sin(angle) * radius);

            int ax = Math.floorDiv(cx, WorldScaleConstants.AREA_CHUNKS);
            int az = Math.floorDiv(cz, WorldScaleConstants.AREA_CHUNKS);
            AreaField area = TerrainSimulator.getOrComputeArea(geoSeed, ax, az, creationTicks);
            int lx = Math.floorMod(cx, WorldScaleConstants.AREA_CHUNKS);
            int lz = Math.floorMod(cz, WorldScaleConstants.AREA_CHUNKS);
            int elev = area.elevMilli()[area.index(lx, lz)];

            if (elev >= 0 && elev <= 120) {
                return new int[]{cx, cz};
            }
            if (!hasLandFallback && elev >= 0) {
                fallbackX = cx;
                fallbackZ = cz;
                hasLandFallback = true;
            }
        }
        return new int[]{fallbackX, fallbackZ};
    }

    public static void clearCaches() {
        TerrainSimulator.clearCache();
        RoadEvolutionEngine.clearCache();
    }

    private static long deriveSubSeed(long worldSeed, long salt) {
        return mix64(worldSeed ^ salt);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
