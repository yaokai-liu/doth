package loi.doth.world.engine.generation;

import loi.doth.world.data.Civilization.MagicTier;
import loi.doth.world.data.Civilization.PolityState;
import loi.doth.world.data.Civilization.PolityTier;
import loi.doth.world.data.Civilization.SeedSettlement;
import loi.doth.world.data.Civilization.SettlementSnapshot;
import loi.doth.world.data.Culture.AccentProfile;
import loi.doth.world.data.Culture.CulturePhonology;
import loi.doth.world.data.Culture.CultureState;
import loi.doth.world.data.Culture.CultureTier;
import loi.doth.world.data.Culture.GeneratedWord;
import loi.doth.world.data.Evolution.ChronicleEntry;
import loi.doth.world.data.Evolution.EvolutionResult;
import loi.doth.world.data.Evolution.RoadNode;
import loi.doth.world.data.Evolution.RoadSegment;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.GeoAnomaly;
import loi.doth.config.WorldScaleConstants;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SettlementEvolutionEngine {

    public static final int YEARS_PER_STEP = 10;
    public static final int TOTAL_STEPS = 500;

    public static final double MIN_MIGRATION_POPULATION = 240.0;
    public static final double MIGRATION_SPLIT_RATIO = 0.28;
    public static final double MIN_OUTPOST_SPACING_CHUNKS = 56.0;
    public static final int MAX_OUTPOSTS_PER_POLITY = 12;

    public static final int CITY_STATE_MIN_SETTLEMENTS = 3;
    public static final double BRONZE_WEAPON_TECH = 2.4;
    public static final double IRON_WEAPON_TECH = 6.2;
    public static final double DEMON_SUMMON_MAGIC = 2.6;
    public static final double GOD_DEMON_MAGIC = 6.8;
    public static final double DEMON_MILITARY_BONUS = 0.35;
    public static final double MAIN_TERRITORY_MIN_RATIO = 0.78;
    public static final double LEAGUE_MIN_ATTITUDE = 0.58;
    public static final int NATION_MIN_STABLE_STEPS = 12;
    public static final double EPOCHAL_CHANCE_PER_500_STEPS = 0.35;

    private static final class MutableSettlement {
        final String settlementId;
        final String displayName;
        final String ipaName;
        String polityId;
        final String cultureId;
        final double chunkX;
        final double chunkZ;
        long resourceMask;
        final long seed;
        final boolean maritimeTribe;
        double population = 120.0;
        double reserve = 4200.0;
        double techLevel = 0.4;
        double magicLevel = 0.2;
        int outpostSeq = 0;
        boolean alive = true;

        MutableSettlement(
                String settlementId,
                String displayName,
                String ipaName,
                String polityId,
                String cultureId,
                double chunkX,
                double chunkZ,
                long resourceMask,
                long seed,
                boolean maritimeTribe
        ) {
            this.settlementId = settlementId;
            this.displayName = displayName;
            this.ipaName = ipaName;
            this.polityId = polityId;
            this.cultureId = cultureId;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.resourceMask = resourceMask;
            this.seed = seed;
            this.maritimeTribe = maritimeTribe;
        }

        MagicTier magicTier() {
            if (magicLevel >= GOD_DEMON_MAGIC) {
                return MagicTier.GOD_DEMON;
            }
            if (magicLevel >= DEMON_SUMMON_MAGIC) {
                return MagicTier.DEMON_SUMMON;
            }
            return MagicTier.NONE;
        }
    }

    private SettlementEvolutionEngine() {
    }

    /**
     * 从 step = 1 (year = 10) 推进到 targetEra（上限 TOTAL_STEPS）；targetEra <= 0 时不执行演化。
     */
    public static EvolutionResult evolveToEra(
            long worldSeed,
            long geoSeed,
            int creationTicks,
            int targetEra,
            List<SeedSettlement> seeds,
            Map<String, CulturePhonology> initialPhonologies,
            Map<String, String> initialCultureNames
    ) {
        int clampedTarget = Math.clamp(targetEra, 0, TOTAL_STEPS);
        Map<String, CulturePhonology> safePhonologies =
                initialPhonologies != null ? initialPhonologies : Map.of();
        Map<String, String> safeCultureNames =
                initialCultureNames != null ? initialCultureNames : Map.of();

        List<MutableSettlement> all = new ArrayList<>(seeds.size());
        Map<String, PolityTier> polityTiers = new LinkedHashMap<>();
        Map<String, String> polityCulture = new LinkedHashMap<>();
        Map<String, Integer> cultureStableSteps = new LinkedHashMap<>();
        Map<String, CultureTier> cultureTiers = new LinkedHashMap<>();
        Map<String, CulturePhonology> culturePhonologies = new LinkedHashMap<>();
        Map<String, String> cultureLatinNames = new LinkedHashMap<>();
        Map<String, String> cultureIpaNames = new LinkedHashMap<>();
        List<GeoAnomaly> anomalies = new ArrayList<>();
        List<ChronicleEntry> chronicles = new ArrayList<>();

        for (SeedSettlement s : seeds) {
            String siteLatin = s.displayName() != null ? s.displayName() : s.settlementId();
            String siteIpa = s.ipaName() != null ? s.ipaName() : "";
            all.add(new MutableSettlement(
                    s.settlementId(),
                    siteLatin,
                    siteIpa,
                    s.polityId(),
                    s.cultureId(),
                    s.site().centerX(),
                    s.site().centerZ(),
                    s.site().resourceMask(),
                    s.seed(),
                    s.site().maritimeTribe()
            ));
            polityTiers.putIfAbsent(s.polityId(), PolityTier.SETTLEMENT);
            polityCulture.putIfAbsent(s.polityId(), s.cultureId());
            cultureStableSteps.putIfAbsent(s.cultureId(), 0);
            cultureTiers.putIfAbsent(s.cultureId(), CultureTier.LOCAL_CULTURE);
            culturePhonologies.computeIfAbsent(s.cultureId(), cid -> {
                CulturePhonology provided = safePhonologies.get(cid);
                if (provided != null) {
                    return provided;
                }
                AccentProfile accent = PhonologyGenerator.sampleAccentFromTerrain(
                        geoSeed,
                        creationTicks,
                        s.site().baseChunkX() + 1,
                        s.site().baseChunkZ() + 1
                );
                return PhonologyGenerator.createPhonology(
                        mix64(worldSeed ^ cid.hashCode()),
                        PhonologyGenerator.styleOf(s.site().centerBiome()),
                        accent
                );
            });
            cultureLatinNames.putIfAbsent(
                    s.cultureId(),
                    safeCultureNames.getOrDefault(s.cultureId(), s.cultureId())
            );
            cultureIpaNames.putIfAbsent(s.cultureId(), "");
        }

        int epochalStep = -1;
        double epochalRoll = unit01(mix64(worldSeed ^ 0xE90C4A100001L));
        if (epochalRoll < EPOCHAL_CHANCE_PER_500_STEPS && !all.isEmpty()) {
            epochalStep = 120 + (int) Math.floor(unit01(mix64(worldSeed ^ 0xE90C4A100002L)) * 300);
        }

        List<RoadSegment> currentRoads = List.of();
        Map<String, List<String>> leagueMembersByPolity = new HashMap<>();

        // era = 0 (year = 0) 保留开局初始态，从 step = 1 (year = 10) 开始演化
        for (int step = 1; step <= clampedTarget; step++) {
            int year = step * YEARS_PER_STEP;
            double geoTime = creationTicks + step * TerrainSimulator.CREATION_TICKS_PER_CIV_STEP;

            if (step == epochalStep) {
                anomalies.add(triggerEpochalEvent(worldSeed, step, year, all, chronicles));
            }

            if (step == 1 || step % 5 == 0) {
                List<RoadNode> roadNodes = new ArrayList<>(all.size());
                for (MutableSettlement ms : all) {
                    if (!ms.alive) {
                        continue;
                    }
                    double scale = Math.clamp(Math.sqrt(ms.population / 220.0), 0.35, 1.8);
                    roadNodes.add(new RoadNode(
                            ms.settlementId,
                            ms.polityId,
                            ms.chunkX,
                            ms.chunkZ,
                            ms.resourceMask,
                            scale
                    ));
                }
                currentRoads = RoadEvolutionEngine.getOrBuildRoadsAtStep(
                        worldSeed, geoSeed, geoTime, step, roadNodes
                );
            }

            Map<String, Long> polityMasks = new HashMap<>();
            Map<String, Integer> politySiteCounts = new HashMap<>();
            for (MutableSettlement ms : all) {
                if (!ms.alive) {
                    continue;
                }
                polityMasks.merge(ms.polityId, ms.resourceMask, (a, b) -> a | b);
                politySiteCounts.merge(ms.polityId, 1, Integer::sum);
            }

            List<MutableSettlement> newlyFounded = new ArrayList<>();
            for (MutableSettlement ms : all) {
                if (!ms.alive) {
                    continue;
                }
                int diverseKinds = Long.bitCount(polityMasks.getOrDefault(ms.polityId, ms.resourceMask));

                double magicAffinity = 0.35 + 0.95 * unit01(mix64(ms.seed ^ 0xA11CE5L));
                double techAffinity = 0.55 + 0.70 * unit01(mix64(ms.seed ^ 0xB0B7E3L));
                ms.techLevel += (0.011 + 0.0022 * Math.log1p(ms.population)) * techAffinity;
                ms.magicLevel += (0.009 + 0.0020 * Math.log1p(ms.population)) * magicAffinity;

                double militaryMult = ms.magicTier() == MagicTier.DEMON_SUMMON
                        ? (1.0 + DEMON_MILITARY_BONUS)
                        : (ms.magicTier() == MagicTier.GOD_DEMON ? 1.85 : 1.0);

                double shock = computeShockAt(anomalies, ms.chunkX, ms.chunkZ, step);
                if (shock > 0.0) {
                    ms.population *= Math.max(0.05, 1.0 - shock * 0.45);
                    ms.reserve *= Math.max(0.10, 1.0 - shock * 0.30);
                }

                double harvest = Math.min(
                        ms.reserve,
                        (32.0 + diverseKinds * 9.5) * (0.85 + 0.15 * militaryMult)
                );
                ms.reserve = Math.max(400.0, ms.reserve - harvest * 0.08 + 26.0 + diverseKinds * 6.0);
                double demand = ms.population * (0.20 + ms.techLevel * 0.014);

                if (harvest >= demand) {
                    double surplusRatio = Math.min(1.0, (harvest - demand) / Math.max(1.0, demand));
                    ms.population *= (1.0 + Math.min(0.085, 0.018 + surplusRatio * 0.055));
                } else {
                    ms.population *= 0.94;
                }

                if (ms.population < 22.0) {
                    ms.alive = false;
                    continue;
                }

                int ownedCount = politySiteCounts.getOrDefault(ms.polityId, 1);
                if (ms.population >= MIN_MIGRATION_POPULATION
                        && ownedCount < MAX_OUTPOSTS_PER_POLITY
                        && harvest > demand) {
                    MutableSettlement child = tryMigrateOutpost(
                            worldSeed,
                            geoSeed,
                            geoTime,
                            step,
                            ms,
                            all,
                            newlyFounded,
                            currentRoads,
                            culturePhonologies
                    );
                    if (child != null) {
                        newlyFounded.add(child);
                        politySiteCounts.put(ms.polityId, ownedCount + 1);
                    }
                }

                if (ms.magicTier() == MagicTier.GOD_DEMON
                        && unit01(mix64(ms.seed ^ (step * 0x9E3779B97F4A7C15L) ^ 0x60DDE0L)) < 0.004) {
                    double radius = sampleRadiusAroundMean(
                            ms.seed ^ step,
                            WorldScaleConstants.MEAN_GOD_DEMON_RADIUS_CHUNKS,
                            0.35,
                            WorldScaleConstants.AREA_CHUNKS * 2.0,
                            WorldScaleConstants.LOCAL_CHUNKS
                    );
                    int duration = 80 + (int) Math.floor(unit01(mix64(ms.seed ^ (step * 7L))) * 170);
                    anomalies.add(new GeoAnomaly(
                            "GD_" + ms.polityId + "_" + step,
                            false,
                            ms.chunkX,
                            ms.chunkZ,
                            radius,
                            step,
                            duration,
                            95,
                            -0.18f,
                            0.12f,
                            0.25
                    ));
                    chronicles.add(new ChronicleEntry(
                            step,
                            year,
                            "GOD_DEMON_RITUAL",
                            ms.polityId,
                            ms.polityId + " reshaped terrain across "
                                    + WorldScaleConstants.formatGameLength(radius * 2.0)
                    ));
                }
            }
            all.addAll(newlyFounded);

            updateAscensions(
                    worldSeed,
                    step,
                    year,
                    all,
                    currentRoads,
                    polityTiers,
                    leagueMembersByPolity,
                    cultureStableSteps,
                    cultureTiers,
                    culturePhonologies,
                    cultureLatinNames,
                    cultureIpaNames,
                    chronicles
            );
        }

        List<SettlementSnapshot> finalSnapshots = new ArrayList<>(all.size());
        Map<String, Integer> finalCounts = new HashMap<>();
        for (MutableSettlement ms : all) {
            if (ms.alive) {
                finalCounts.merge(ms.polityId, 1, Integer::sum);
            }
            finalSnapshots.add(new SettlementSnapshot(
                    ms.settlementId,
                    ms.displayName,
                    ms.ipaName,
                    ms.polityId,
                    ms.cultureId,
                    ms.chunkX,
                    ms.chunkZ,
                    ms.resourceMask,
                    ms.population,
                    ms.techLevel,
                    ms.magicLevel,
                    ms.magicTier(),
                    ms.alive
            ));
        }

        Map<String, PolityState> finalPolities = new LinkedHashMap<>();
        for (Map.Entry<String, PolityTier> e : polityTiers.entrySet()) {
            String pid = e.getKey();
            double radius = sampleRadiusAroundMean(
                    worldSeed ^ pid.hashCode(),
                    WorldScaleConstants.MEAN_CITY_STATE_RADIUS_CHUNKS,
                    0.35,
                    WorldScaleConstants.AREA_CHUNKS,
                    WorldScaleConstants.LOCAL_CHUNKS * 1.5
            );
            finalPolities.put(pid, new PolityState(
                    pid,
                    polityCulture.getOrDefault(pid, ""),
                    e.getValue(),
                    radius,
                    finalCounts.getOrDefault(pid, 0),
                    leagueMembersByPolity.getOrDefault(pid, List.of())
            ));
        }

        Map<String, CultureState> finalCultures = new LinkedHashMap<>();
        for (Map.Entry<String, CultureTier> e : cultureTiers.entrySet()) {
            String cid = e.getKey();
            finalCultures.put(cid, new CultureState(
                    cid,
                    cultureLatinNames.getOrDefault(cid, cid),
                    cultureIpaNames.getOrDefault(cid, ""),
                    e.getValue(),
                    cultureStableSteps.getOrDefault(cid, 0),
                    culturePhonologies.get(cid)
            ));
        }

        return new EvolutionResult(
                clampedTarget,
                clampedTarget * YEARS_PER_STEP,
                finalSnapshots,
                finalPolities,
                finalCultures,
                currentRoads,
                anomalies,
                chronicles
        );
    }

    private static void updateAscensions(
            long worldSeed,
            int step,
            int year,
            List<MutableSettlement> all,
            List<RoadSegment> roads,
            Map<String, PolityTier> polityTiers,
            Map<String, List<String>> leagueMembersByPolity,
            Map<String, Integer> cultureStableSteps,
            Map<String, CultureTier> cultureTiers,
            Map<String, CulturePhonology> culturePhonologies,
            Map<String, String> cultureLatinNames,
            Map<String, String> cultureIpaNames,
            List<ChronicleEntry> chronicles
    ) {
        Map<String, List<MutableSettlement>> byPolity = new LinkedHashMap<>();
        for (MutableSettlement ms : all) {
            if (ms.alive) {
                byPolity.computeIfAbsent(ms.polityId, k -> new ArrayList<>()).add(ms);
            }
        }

        Set<String> nationGradeCultures = new HashSet<>();
        for (Map.Entry<String, List<MutableSettlement>> entry : byPolity.entrySet()) {
            String pid = entry.getKey();
            List<MutableSettlement> sites = entry.getValue();
            PolityTier curTier = polityTiers.getOrDefault(pid, PolityTier.SETTLEMENT);

            double maxTech = 0.0;
            double maxMagic = 0.0;
            for (MutableSettlement s : sites) {
                maxTech = Math.max(maxTech, s.techLevel);
                maxMagic = Math.max(maxMagic, s.magicLevel);
            }

            boolean bronzeOrDemon = maxTech >= BRONZE_WEAPON_TECH || maxMagic >= DEMON_SUMMON_MAGIC;
            boolean ironOrGodDemon = maxTech >= IRON_WEAPON_TECH || maxMagic >= GOD_DEMON_MAGIC;

            if (curTier == PolityTier.SETTLEMENT
                    && sites.size() >= CITY_STATE_MIN_SETTLEMENTS
                    && bronzeOrDemon) {
                curTier = PolityTier.CITY_STATE;
                polityTiers.put(pid, curTier);
                chronicles.add(new ChronicleEntry(
                        step,
                        year,
                        "CITY_STATE_FORMED",
                        pid,
                        pid + " formed a city-state across " + sites.size() + " settlements"
                ));
            }

            if (curTier == PolityTier.CITY_STATE && ironOrGodDemon) {
                double mainRatio = mainConnectedTerritoryRatio(
                        sites,
                        WorldScaleConstants.MEAN_CITY_STATE_RADIUS_CHUNKS
                );
                if (sites.size() >= 4 && mainRatio >= MAIN_TERRITORY_MIN_RATIO) {
                    curTier = PolityTier.STATE;
                    polityTiers.put(pid, curTier);
                    chronicles.add(new ChronicleEntry(
                            step,
                            year,
                            "STATE_FORMED",
                            pid,
                            pid + " unified into a state"
                    ));
                } else {
                    List<String> partners = findAlignedCityStates(
                            worldSeed, pid, step, byPolity, polityTiers, roads
                    );
                    if (!partners.isEmpty()) {
                        curTier = PolityTier.LEAGUE;
                        polityTiers.put(pid, curTier);
                        List<String> members = new ArrayList<>(partners.size() + 1);
                        members.add(pid);
                        members.addAll(partners);
                        leagueMembersByPolity.put(pid, members);
                        chronicles.add(new ChronicleEntry(
                                step,
                                year,
                                "LEAGUE_FORMED",
                                pid,
                                pid + " formed a league of " + members.size() + " city-states"
                        ));
                    }
                }
            }

            if (curTier == PolityTier.STATE || curTier == PolityTier.LEAGUE) {
                nationGradeCultures.add(sites.getFirst().cultureId);
            }
        }

        for (String cid : cultureTiers.keySet()) {
            if (nationGradeCultures.contains(cid)) {
                int stable = cultureStableSteps.getOrDefault(cid, 0) + 1;
                cultureStableSteps.put(cid, stable);
                if (stable >= NATION_MIN_STABLE_STEPS
                        && cultureTiers.get(cid) == CultureTier.LOCAL_CULTURE) {
                    cultureTiers.put(cid, CultureTier.NATION_PEOPLE);
                    CulturePhonology base = culturePhonologies.get(cid);
                    long shiftSeed = mix64(worldSeed ^ (cid.hashCode() * 0x9E3779B97F4A7C15L) ^ step);
                    CulturePhonology evolved = PhonologyGenerator.evolvePhonology(base, shiftSeed);
                    int syllables = 2 + Math.floorMod((int) shiftSeed, 2);
                    GeneratedWord nationWord = PhonologyGenerator.generateWord(
                            evolved,
                            shiftSeed ^ 0x4E4154L,
                            syllables
                    );

                    String oldName = cultureLatinNames.getOrDefault(cid, cid);
                    culturePhonologies.put(cid, evolved);
                    cultureLatinNames.put(cid, nationWord.latin());
                    cultureIpaNames.put(cid, nationWord.ipa());

                    chronicles.add(new ChronicleEntry(
                            step,
                            year,
                            "NATION_PEOPLE_EMERGED",
                            cid,
                            oldName + " coalesced into nation-people "
                                    + nationWord.latin() + " " + nationWord.ipa()
                    ));
                }
            }
        }
    }

    private static double mainConnectedTerritoryRatio(List<MutableSettlement> sites, double linkRadius) {
        if (sites.isEmpty()) {
            return 0.0;
        }
        int n = sites.size();
        boolean[] visited = new boolean[n];
        int largest = 0;
        for (int i = 0; i < n; i++) {
            if (visited[i]) {
                continue;
            }
            int count = 0;
            Deque<Integer> queue = new ArrayDeque<>();
            queue.add(i);
            visited[i] = true;
            while (!queue.isEmpty()) {
                int cur = queue.poll();
                count++;
                MutableSettlement a = sites.get(cur);
                for (int j = 0; j < n; j++) {
                    if (visited[j]) {
                        continue;
                    }
                    MutableSettlement b = sites.get(j);
                    if (Math.hypot(a.chunkX - b.chunkX, a.chunkZ - b.chunkZ) <= linkRadius * 1.4) {
                        visited[j] = true;
                        queue.add(j);
                    }
                }
            }
            if (count > largest) {
                largest = count;
            }
        }
        return largest / (double) n;
    }

    private static List<String> findAlignedCityStates(
            long worldSeed,
            String selfPolityId,
            int step,
            Map<String, List<MutableSettlement>> byPolity,
            Map<String, PolityTier> polityTiers,
            List<RoadSegment> roads
    ) {
        List<String> aligned = new ArrayList<>();
        for (Map.Entry<String, List<MutableSettlement>> entry : byPolity.entrySet()) {
            String otherId = entry.getKey();
            if (otherId.equals(selfPolityId)) {
                continue;
            }
            PolityTier otherTier = polityTiers.getOrDefault(otherId, PolityTier.SETTLEMENT);
            if (otherTier != PolityTier.CITY_STATE && otherTier != PolityTier.LEAGUE) {
                continue;
            }
            if (!RoadEvolutionEngine.hasCrossPolityRoad(selfPolityId, otherId, step, roads)) {
                continue;
            }
            double attitude = RoadEvolutionEngine.deterministicAttitude(worldSeed, selfPolityId, otherId);
            if (attitude + RoadEvolutionEngine.CROSS_POLITY_ATTITUDE_BONUS >= LEAGUE_MIN_ATTITUDE) {
                aligned.add(otherId);
            }
        }
        return aligned;
    }

    private static MutableSettlement tryMigrateOutpost(
            long worldSeed,
            long geoSeed,
            double geoTime,
            int step,
            MutableSettlement parent,
            List<MutableSettlement> existingSites,
            List<MutableSettlement> pendingNewSites,
            List<RoadSegment> roads,
            Map<String, CulturePhonology> culturePhonologies
    ) {
        for (int attempt = 0; attempt < 8; attempt++) {
            long mSeed = mix64(
                    worldSeed
                            ^ parent.seed
                            ^ (step * 0xD1B54A32D192ED03L)
                            ^ (attempt * 0x9E3779B97F4A7C15L)
                            ^ 0x7711L
            );
            double angle = unit01(mSeed) * Math.PI * 2.0;
            double dist = 72.0 + unit01(mix64(mSeed ^ 0x11L)) * 148.0;
            double tx = parent.chunkX + Math.cos(angle) * dist;
            double tz = parent.chunkZ + Math.sin(angle) * dist;

            int cx = (int) Math.floor(tx);
            int cz = (int) Math.floor(tz);
            int ax = Math.floorDiv(cx, WorldScaleConstants.AREA_CHUNKS);
            int az = Math.floorDiv(cz, WorldScaleConstants.AREA_CHUNKS);
            AreaField field = TerrainSimulator.getOrComputeArea(geoSeed, ax, az, geoTime);
            int lx = Math.floorMod(cx, WorldScaleConstants.AREA_CHUNKS);
            int lz = Math.floorMod(cz, WorldScaleConstants.AREA_CHUNKS);
            int idx = field.index(lx, lz);
            int elev = field.elevMilli()[idx];

            // 深海 (< -50) 拒绝；浅海 [-50, 0) 以陆地概率的 1/3 生成海旅部落
            if (elev < SettlementEvaluator.DEEP_OCEAN_MAX_ELEV_MILLI) {
                continue;
            }
            boolean isMaritime = elev < SettlementEvaluator.SHALLOW_SEA_MAX_ELEV_MILLI;
            if (isMaritime) {
                double maritimeRoll = unit01(mix64(mSeed ^ 0x4D41524954494D45L));
                if (maritimeRoll >= SettlementEvaluator.MARITIME_SPAWN_CHANCE) {
                    continue;
                }
            }

            if (isTooCloseToAny(tx, tz, isMaritime, existingSites)
                    || isTooCloseToAny(tx, tz, isMaritime, pendingNewSites)) {
                continue;
            }

            double roadBonus = RoadEvolutionEngine.computeRoadMigrationBonus(tx, tz, step, roads);
            double chance = Math.clamp(0.14 + roadBonus, 0.05, 0.72);
            if (unit01(mix64(mSeed ^ 0x22L)) >= chance) {
                return null;
            }

            double movedPop = parent.population * MIGRATION_SPLIT_RATIO;
            parent.population -= movedPop;
            int seq = parent.outpostSeq++;

            long shiftSeed = mix64(mSeed ^ (step * 0x94D049BB133111EBL));
            CulturePhonology parentPhonology = culturePhonologies.get(parent.cultureId);
            CulturePhonology dialect = PhonologyGenerator.evolvePhonology(parentPhonology, shiftSeed);
            AccentProfile newAccent = PhonologyGenerator.sampleAccentFromTerrain(geoSeed, geoTime, cx, cz);
            CulturePhonology localized = PhonologyGenerator.createPhonology(
                    shiftSeed ^ 0x517E01L,
                    dialect.style(),
                    newAccent
            );
            GeneratedWord childWord = PhonologyGenerator.generateWord(localized, mSeed ^ 0x5E7702L, 2);

            MutableSettlement child = new MutableSettlement(
                    parent.settlementId + "_m" + seq,
                    childWord.latin(),
                    childWord.ipa(),
                    parent.polityId,
                    parent.cultureId,
                    tx,
                    tz,
                    field.resourceMasks()[idx],
                    mSeed,
                    isMaritime
            );
            child.population = movedPop;
            child.techLevel = parent.techLevel * 0.92;
            child.magicLevel = parent.magicLevel * 0.92;
            return child;
        }
        return null;
    }

    private static boolean isTooCloseToAny(
            double x,
            double z,
            boolean maritime,
            List<MutableSettlement> sites
    ) {
        for (MutableSettlement other : sites) {
            if (!other.alive) {
                continue;
            }
            double spacing = (maritime || other.maritimeTribe)
                    ? MIN_OUTPOST_SPACING_CHUNKS * SettlementEvaluator.MARITIME_EXCLUSION_MULTIPLIER
                    : MIN_OUTPOST_SPACING_CHUNKS;
            double dx = x - other.chunkX;
            double dz = z - other.chunkZ;
            if (dx * dx + dz * dz < spacing * spacing) {
                return true;
            }
        }
        return false;
    }

    private static GeoAnomaly triggerEpochalEvent(
            long worldSeed,
            int step,
            int year,
            List<MutableSettlement> all,
            List<ChronicleEntry> chronicles
    ) {
        MutableSettlement anchor = all.get(Math.floorMod((int) worldSeed, all.size()));
        double radius = sampleRadiusAroundMean(
                worldSeed ^ 0xE90C4A1L,
                WorldScaleConstants.MEAN_EPOCHAL_RADIUS_CHUNKS,
                0.35,
                WorldScaleConstants.MIN_EPOCHAL_RADIUS_CHUNKS,
                WorldScaleConstants.LANDY_CHUNKS * 0.625
        );
        boolean collapseType = unit01(mix64(worldSeed ^ 0xE90C4A2L)) < 0.5;
        int duration = 250 + (int) Math.floor(unit01(mix64(worldSeed ^ 0xE90C4A3L)) * 250);

        GeoAnomaly anomaly = new GeoAnomaly(
                "EPOCHAL_" + step,
                true,
                anchor.chunkX,
                anchor.chunkZ,
                radius,
                step,
                duration,
                collapseType ? 0 : -160,
                collapseType ? 0.0f : -0.35f,
                collapseType ? 0.0f : -0.25f,
                collapseType ? 0.92 : 0.35
        );
        chronicles.add(new ChronicleEntry(
                step,
                year,
                collapseType ? "EPOCHAL_COLLAPSE" : "EPOCHAL_CLIMATE_SHIFT",
                anomaly.id(),
                "Epochal upheaval swept across " + WorldScaleConstants.formatGameLength(radius * 2.0)
        ));
        return anomaly;
    }

    private static double computeShockAt(List<GeoAnomaly> anomalies, double x, double z, int step) {
        double maxShock = 0.0;
        for (GeoAnomaly a : anomalies) {
            double w = a.weightAt(x, z, step);
            if (w > 0.0) {
                maxShock = Math.max(maxShock, w * a.civilizationShock());
            }
        }
        return maxShock;
    }

    public static double sampleRadiusAroundMean(
            long seed,
            double meanRadius,
            double spreadRatio,
            double hardMin,
            double hardMax
    ) {
        double u1 = unit01(mix64(seed ^ 0xA24BAED4963EE407L));
        double u2 = unit01(mix64(seed ^ 0x9FB21C651E98DF25L));
        double centered = (u1 + u2) - 1.0;
        return Math.clamp(meanRadius * (1.0 + centered * spreadRatio), hardMin, hardMax);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit01(long hash) {
        return (hash >>> 11) * (1.0 / (1L << 53));
    }
}
