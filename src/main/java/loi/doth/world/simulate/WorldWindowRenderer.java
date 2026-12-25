package loi.doth.world.simulate;

import loi.doth.world.data.Civilization.PolityState;
import loi.doth.world.data.Civilization.SettlementSnapshot;
import loi.doth.world.data.Culture.CultureArchetype;
import loi.doth.world.data.Culture.CultureState;
import loi.doth.world.data.Evolution.EvolutionResult;
import loi.doth.world.data.Evolution.RoadPoint;
import loi.doth.world.data.Evolution.RoadSegment;
import loi.doth.world.data.Terrain.BiomeBand;
import loi.doth.world.data.Terrain.SampledCell;
import loi.doth.world.data.World.GeneratedWorld;
import loi.doth.config.WorldScaleConstants;
import loi.doth.world.engine.generation.SettlementEvolutionEngine;
import loi.doth.world.engine.generation.WorldGenerator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

public final class WorldWindowRenderer {

    private static final String[] PALETTE = {
            "#58a6ff", "#f0883e", "#3fb950", "#bc8cff", "#ff7b72", "#39c5cf",
            "#e3b341", "#a5d6ff", "#ffa657", "#7ee787", "#d2a8ff", "#ff9bce"
    };

    private record BiomeVisual(String label, String color) {
    }

    private record WindowKey(long worldSeed, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
    }

    private static final int MAX_CACHED_WORLDS = 8;
    private static final ConcurrentHashMap<WindowKey, Object> WORLD_LOCKS = new ConcurrentHashMap<>();
    private static final Map<WindowKey, GeneratedWorld> WORLD_CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<WindowKey, GeneratedWorld> eldest) {
                            return size() > MAX_CACHED_WORLDS;
                        }
                    }
            );

    private static final Map<BiomeBand, BiomeVisual> BIOME_VISUALS = new EnumMap<>(BiomeBand.class);

    static {
        BIOME_VISUALS.put(BiomeBand.OCEAN, new BiomeVisual("海洋", "#1f4e78"));
        BIOME_VISUALS.put(BiomeBand.COAST, new BiomeVisual("海岸", "#3c7a89"));
        BIOME_VISUALS.put(BiomeBand.PLAINS, new BiomeVisual("平原", "#5b8c51"));
        BIOME_VISUALS.put(BiomeBand.STEPPE, new BiomeVisual("草原", "#98a256"));
        BIOME_VISUALS.put(BiomeBand.FOREST, new BiomeVisual("森林", "#33663e"));
        BIOME_VISUALS.put(BiomeBand.TAIGA, new BiomeVisual("针叶林", "#2d5246"));
        BIOME_VISUALS.put(BiomeBand.DESERT, new BiomeVisual("沙漠", "#c29b48"));
        BIOME_VISUALS.put(BiomeBand.TUNDRA, new BiomeVisual("苔原", "#7d8c82"));
        BIOME_VISUALS.put(BiomeBand.MOUNTAINS, new BiomeVisual("山地", "#7c838c"));
        BIOME_VISUALS.put(BiomeBand.VOLCANIC, new BiomeVisual("火山", "#6e4742"));
        BIOME_VISUALS.put(BiomeBand.ICE_CAVES, new BiomeVisual("冰洞", "#72b5d8"));
    }

    private WorldWindowRenderer() {
    }

    public static void clearCache() {
        WORLD_CACHE.clear();
    }

    public static String renderChunkWindowJson(
            long worldSeed,
            int ox,
            int oz,
            int size,
            int step,
            int era,
            boolean includeMeta
    ) {
        return renderChunkWindowJson(worldSeed, ox, oz, size, step, era, includeMeta, true);
    }

    /**
     * 仅通过 WorldGenerator 获取数据，并输出与前端一致的 JSON 结构：
     * 1. 纯地形模式直接走 WorldGenerator.sampleTerrainCell，跳过选址与 500 轮文明演化；
     * 2. 开启文明层时按 Local (1024x1024 Chunk) 对齐并加锁缓存 GeneratedWorld，避免同区域并发瓦片重复演化。
     */
    public static String renderChunkWindowJson(
            long worldSeed,
            int ox,
            int oz,
            int size,
            int step,
            int era,
            boolean includeMeta,
            boolean enableCivilization
    ) {
        int safeSize = Math.max(1, size);
        int safeStep = Math.max(1, step);
        int spanChunks = safeSize * safeStep;
        int viewMaxX = ox + spanChunks;
        int viewMaxZ = oz + spanChunks;
        int total = safeSize * safeSize;

        if (!enableCivilization) {
            return renderTerrainOnlyJson(worldSeed, ox, oz, safeSize, safeStep, era, includeMeta);
        }

        GeneratedWorld world = getOrGenerateAlignedWorld(worldSeed, ox, oz, viewMaxX, viewMaxZ);
        EvolutionResult evo = world.evolution();
        int eraCount = Math.max(1, evo.simulatedSteps());
        int clampedStep = Math.clamp(era, 0, eraCount - 1);

        int[] biomeIdx = new int[total];
        int[] cultureIdx = new int[total];
        int[] polityIdx = new int[total];
        int[] siteType = new int[total];
        int[] heightMilli = new int[total];
        Arrays.fill(cultureIdx, -1);
        Arrays.fill(polityIdx, -1);

        List<SettlementSnapshot> activeSites = new ArrayList<>();
        for (SettlementSnapshot s : evo.finalSettlements()) {
            if (s.alive()) {
                activeSites.add(s);
            }
        }

        Map<String, PolityState> polityStates = evo.polities();
        Map<String, CultureState> evolvedCultures = evo.cultures();
        Map<String, CultureArchetype> initialCultures = world.initialCultures();

        Map<String, Integer> cultureOrder = new LinkedHashMap<>();
        List<SettlementSnapshot> cultureReps = new ArrayList<>();
        Map<String, Integer> polityOrder = new LinkedHashMap<>();
        List<SettlementSnapshot> polityReps = new ArrayList<>();

        for (SettlementSnapshot s : activeSites) {
            if (cultureOrder.putIfAbsent(s.cultureId(), cultureReps.size()) == null) {
                cultureReps.add(s);
            }
            if (polityOrder.putIfAbsent(s.polityId(), polityReps.size()) == null) {
                polityReps.add(s);
            }
        }

        int oceanOrd = BiomeBand.OCEAN.ordinal();
        IntStream.range(0, safeSize).parallel().forEach(dz -> {
            int cz = oz + dz * safeStep;
            int rowOffset = dz * safeSize;
            for (int dx = 0; dx < safeSize; dx++) {
                int cx = ox + dx * safeStep;
                int i = rowOffset + dx;

                SampledCell cell = world.sampleCellAtStep(cx, cz, clampedStep);
                biomeIdx[i] = cell.biomeOrdinal();
                heightMilli[i] = cell.elevMilli();

                if (cell.biomeOrdinal() != oceanOrd && cell.elevMilli() >= -20) {
                    SettlementSnapshot owner = findControllingSite(
                            cx, cz, cell.biomeOrdinal(), cell.elevMilli(), activeSites, polityStates
                    );
                    if (owner != null) {
                        cultureIdx[i] = cultureOrder.getOrDefault(owner.cultureId(), -1);
                        polityIdx[i] = polityOrder.getOrDefault(owner.polityId(), -1);
                    }
                }
            }
        });

        markSiteMarkers(safeSize, safeStep, ox, oz, biomeIdx, polityIdx, siteType);

        List<SettlementSnapshot> insideWindow = new ArrayList<>();
        for (SettlementSnapshot s : activeSites) {
            if (s.chunkX() >= ox && s.chunkX() < viewMaxX
                    && s.chunkZ() >= oz && s.chunkZ() < viewMaxZ) {
                insideWindow.add(s);
            }
        }

        List<RoadSegment> visibleRoads = evo.finalRoads().stream()
                .filter(r -> r.builtStep() <= clampedStep && r.waypoints().size() >= 2)
                .filter(r -> intersectsWindow(r.waypoints(), ox, oz, viewMaxX, viewMaxZ))
                .toList();

        StringBuilder sb = new StringBuilder(total * 8 + 512);
        sb.append("{\"ox\":").append(ox)
                .append(",\"oz\":").append(oz)
                .append(",\"size\":").append(safeSize)
                .append(",\"era\":").append(clampedStep)
                .append(",\"eraCount\":").append(eraCount);
        if (includeMeta) {
            sb.append(",\"biomesMeta\":[");
            fillBiomesMeta(BiomeBand.values(), sb);
            sb.append(']');
        }

        sb.append(",\"cultures\":[");
        for (int i = 0; i < cultureReps.size(); i++) {
            if (i > 0) sb.append(',');
            SettlementSnapshot rep = cultureReps.get(i);
            String cid = rep.cultureId();
            CultureState cs = evolvedCultures.get(cid);
            CultureArchetype arch = initialCultures.get(cid);
            String name = cs != null ? cs.displayName() : (arch != null ? arch.displayName() : cid);
            String ipa = cs != null ? cs.ipaName() : (arch != null ? arch.ipaName() : "");
            String style = arch != null ? arch.styleGroup().name() : "TEMPERATE";
            sb.append("{\"id\":").append(q(cid))
                    .append(",\"name\":").append(q(name))
                    .append(",\"ipa\":").append(q(ipa))
                    .append(",\"style\":").append(q(style))
                    .append(",\"color\":").append(q(colorOf(cid)))
                    .append(",\"cx\":").append(rep.chunkX())
                    .append(",\"cz\":").append(rep.chunkZ()).append('}');
        }

        sb.append("],\"polities\":[");
        for (int i = 0; i < polityReps.size(); i++) {
            if (i > 0) sb.append(',');
            SettlementSnapshot rep = polityReps.get(i);
            String pid = rep.polityId();
            sb.append("{\"id\":").append(q(pid))
                    .append(",\"name\":").append(q(rep.displayName()))
                    .append(",\"color\":").append(q(colorOf(pid)))
                    .append(",\"cx\":").append(rep.chunkX())
                    .append(",\"cz\":").append(rep.chunkZ())
                    .append(",\"founded\":0")
                    .append(",\"collapsed\":-1}");
        }

        sb.append("],\"settlements\":[");
        for (int i = 0; i < insideWindow.size(); i++) {
            if (i > 0) sb.append(',');
            SettlementSnapshot s = insideWindow.get(i);
            sb.append("{\"id\":").append(q(s.settlementId()))
                    .append(",\"name\":").append(q(s.displayName()))
                    .append(",\"color\":").append(q(colorOf(s.polityId())))
                    .append(",\"cx\":").append(s.chunkX())
                    .append(",\"cz\":").append(s.chunkZ())
                    .append(",\"active\":").append(s.alive())
                    .append(",\"founded\":0}");
        }

        sb.append("],\"figures\":[]");

        sb.append(",\"roads\":[");
        for (int i = 0; i < visibleRoads.size(); i++) {
            if (i > 0) sb.append(',');
            RoadSegment r = visibleRoads.get(i);
            sb.append("{\"id\":").append(q(r.roadId()))
                    .append(",\"from\":").append(q(r.fromSettlementId()))
                    .append(",\"to\":").append(q(r.toSettlementId()))
                    .append(",\"crossPolity\":").append(r.crossPolity())
                    .append(",\"builtEra\":").append(r.builtStep())
                    .append(",\"volume\":").append(r.volume())
                    .append(",\"points\":[");
            List<RoadPoint> pts = r.waypoints();
            for (int j = 0; j < pts.size(); j++) {
                if (j > 0) sb.append(',');
                RoadPoint pt = pts.get(j);
                sb.append('[').append(pt.chunkX()).append(',').append(pt.chunkZ()).append(']');
            }
            sb.append("]}");
        }

        sb.append("],\"b\":");
        appendIntArray(sb, biomeIdx);
        sb.append(",\"c\":");
        appendIntArray(sb, cultureIdx);
        sb.append(",\"p\":");
        appendIntArray(sb, polityIdx);
        sb.append(",\"s\":");
        appendIntArray(sb, siteType);
        sb.append(",\"h\":");
        appendIntArray(sb, heightMilli);
        sb.append('}');
        return sb.toString();
    }

    private static String renderTerrainOnlyJson(
            long worldSeed,
            int ox,
            int oz,
            int size,
            int step,
            int era,
            boolean includeMeta
    ) {
        int eraCount = Math.max(1, SettlementEvolutionEngine.TOTAL_STEPS);
        int clampedStep = Math.clamp(era, 0, eraCount - 1);
        int total = size * size;
        int[] biomeIdx = new int[total];
        int[] heightMilli = new int[total];
        int[] emptyIdx = new int[total];
        int[] zeroSite = new int[total];
        Arrays.fill(emptyIdx, -1);

        IntStream.range(0, size).parallel().forEach(dz -> {
            int cz = oz + dz * step;
            int rowOffset = dz * size;
            for (int dx = 0; dx < size; dx++) {
                int cx = ox + dx * step;
                int i = rowOffset + dx;
                SampledCell cell = WorldGenerator.sampleTerrainCell(worldSeed, cx, cz, clampedStep);
                biomeIdx[i] = cell.biomeOrdinal();
                heightMilli[i] = cell.elevMilli();
            }
        });

        StringBuilder sb = new StringBuilder(total * 6 + 256);
        sb.append("{\"ox\":").append(ox)
                .append(",\"oz\":").append(oz)
                .append(",\"size\":").append(size)
                .append(",\"era\":").append(clampedStep)
                .append(",\"eraCount\":").append(eraCount);
        if (includeMeta) {
            sb.append(",\"biomesMeta\":[");
            fillBiomesMeta(BiomeBand.values(), sb);
            sb.append(']');
        }
        sb.append(",\"cultures\":[],\"polities\":[],\"settlements\":[],\"figures\":[],\"roads\":[],\"b\":");
        appendIntArray(sb, biomeIdx);
        sb.append(",\"c\":");
        appendIntArray(sb, emptyIdx);
        sb.append(",\"p\":");
        appendIntArray(sb, emptyIdx);
        sb.append(",\"s\":");
        appendIntArray(sb, zeroSite);
        sb.append(",\"h\":");
        appendIntArray(sb, heightMilli);
        sb.append('}');
        return sb.toString();
    }

    private static GeneratedWorld getOrGenerateAlignedWorld(
            long worldSeed,
            int ox,
            int oz,
            int viewMaxX,
            int viewMaxZ
    ) {
        int align = WorldScaleConstants.LOCAL_CHUNKS; // 1024
        int alignedMinX = Math.floorDiv(ox, align) * align;
        int alignedMinZ = Math.floorDiv(oz, align) * align;
        int alignedMaxX = (Math.floorDiv(viewMaxX - 1, align) + 1) * align;
        int alignedMaxZ = (Math.floorDiv(viewMaxZ - 1, align) + 1) * align;

        WindowKey key = new WindowKey(
                worldSeed, alignedMinX, alignedMinZ, alignedMaxX, alignedMaxZ
        );
        GeneratedWorld cached = WORLD_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        Object lock = WORLD_LOCKS.computeIfAbsent(key, k -> new Object());
        try {
            synchronized (lock) {
                cached = WORLD_CACHE.get(key);
                if (cached != null) {
                    return cached;
                }
                int margin = WorldScaleConstants.LOCAL_CHUNKS;
                GeneratedWorld built = WorldGenerator.generateForChunkBox(
                        worldSeed,
                        alignedMinX - margin,
                        alignedMinZ - margin,
                        alignedMaxX + margin,
                        alignedMaxZ + margin
                );
                WORLD_CACHE.put(key, built);
                return built;
            }
        } finally {
            WORLD_LOCKS.remove(key, lock);
        }
    }

    private static void markSiteMarkers(
            int size,
            int step,
            int ox,
            int oz,
            int[] biomeIdx,
            int[] polityIdx,
            int[] siteType
    ) {
        int oceanOrd = BiomeBand.OCEAN.ordinal();
        int iceOrd = BiomeBand.ICE_CAVES.ordinal();
        int coastOrd = BiomeBand.COAST.ordinal();
        for (int dz = 1; dz < size - 1; dz++) {
            int cz = oz + dz * step;
            for (int dx = 1; dx < size - 1; dx++) {
                int cx = ox + dx * step;
                if (Math.floorMod(cx, 8) != 4 || Math.floorMod(cz, 8) != 4) {
                    continue;
                }
                int i = dz * size + dx;
                int ord = biomeIdx[i];
                if (ord == oceanOrd) {
                    continue;
                }
                int pid = polityIdx[i];
                boolean isBorder = pid != -1 && (
                        polityIdx[i - 1] != pid || polityIdx[i + 1] != pid
                                || polityIdx[i - size] != pid || polityIdx[i + size] != pid
                );
                if (ord == iceOrd) {
                    siteType[i] = 2;
                } else if (ord == coastOrd) {
                    siteType[i] = 3;
                } else if (isBorder) {
                    siteType[i] = 1;
                }
            }
        }
    }

    public static String renderBiomesMetaJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"biomesMeta\":[");
        fillBiomesMeta(BiomeBand.values(), sb);
        sb.append("]}");
        return sb.toString();
    }

    private static SettlementSnapshot findControllingSite(
            int chunkX,
            int chunkZ,
            int biomeOrdinal,
            int elevMilli,
            List<SettlementSnapshot> activeSites,
            Map<String, PolityState> polityStates
    ) {
        double wx = chunkX + 0.5
                + Math.sin(chunkZ * 0.011 + chunkX * 0.004) * 28.0
                + Math.cos(chunkZ * 0.029 - chunkX * 0.017) * 11.0;
        double wz = chunkZ + 0.5
                + Math.cos(chunkX * 0.011 - chunkZ * 0.004) * 28.0
                + Math.sin(chunkX * 0.029 + chunkZ * 0.017) * 11.0;

        double terrainPenalty = 1.0 + Math.max(0.0, (elevMilli - 140) / 260.0) * 0.55;
        if (biomeOrdinal == BiomeBand.MOUNTAINS.ordinal()
                || biomeOrdinal == BiomeBand.VOLCANIC.ordinal()) {
            terrainPenalty *= 1.32;
        } else if (biomeOrdinal == BiomeBand.DESERT.ordinal()
                || biomeOrdinal == BiomeBand.TUNDRA.ordinal()) {
            terrainPenalty *= 1.18;
        }

        SettlementSnapshot best = null;
        double bestNormDist = 1.0;
        for (SettlementSnapshot s : activeSites) {
            PolityState ps = polityStates.get(s.polityId());
            double radius = ps != null
                    ? ps.influenceRadiusChunks()
                    : WorldScaleConstants.MEAN_CITY_STATE_RADIUS_CHUNKS;
            double dx = wx - s.chunkX();
            double dz = wz - s.chunkZ();
            double angle = Math.atan2(dz, dx);
            double phase = (s.polityId().hashCode() & 0xFFFF) * (Math.PI * 2.0 / 65536.0);
            double lobe = 1.0 + 0.14 * Math.sin(angle * 3.0 + phase)
                    + 0.08 * Math.cos(angle * 5.0 - phase * 0.7);
            double effDist = Math.hypot(dx, dz) * terrainPenalty * lobe;
            double norm = effDist / radius;
            if (norm < bestNormDist) {
                bestNormDist = norm;
                best = s;
            }
        }
        return best;
    }

    private static boolean intersectsWindow(
            List<RoadPoint> pts,
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {
        double rMinX = Double.POSITIVE_INFINITY;
        double rMinZ = Double.POSITIVE_INFINITY;
        double rMaxX = Double.NEGATIVE_INFINITY;
        double rMaxZ = Double.NEGATIVE_INFINITY;
        for (RoadPoint pt : pts) {
            if (pt.chunkX() < rMinX) rMinX = pt.chunkX();
            if (pt.chunkZ() < rMinZ) rMinZ = pt.chunkZ();
            if (pt.chunkX() > rMaxX) rMaxX = pt.chunkX();
            if (pt.chunkZ() > rMaxZ) rMaxZ = pt.chunkZ();
        }
        return rMaxX >= minX && rMinX <= maxX && rMaxZ >= minZ && rMinZ <= maxZ;
    }

    private static void fillBiomesMeta(BiomeBand[] allBiomes, StringBuilder sb) {
        for (int i = 0; i < allBiomes.length; i++) {
            if (i > 0) sb.append(',');
            BiomeVisual vis = BIOME_VISUALS.get(allBiomes[i]);
            sb.append("{\"name\":").append(q(vis.label()))
                    .append(",\"color\":").append(q(vis.color())).append('}');
        }
    }

    private static String colorOf(String id) {
        int h = id == null ? 0 : id.hashCode();
        h ^= (h >>> 16);
        h *= 0x7feb352d;
        h ^= (h >>> 15);
        h *= 0x846ca68b;
        h ^= (h >>> 16);
        return PALETTE[Math.floorMod(h, PALETTE.length)];
    }

    private static void appendIntArray(StringBuilder sb, int[] arr) {
        sb.append('[');
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(arr[i]);
        }
        sb.append(']');
    }

    private static String q(String s) {
        if (s == null) return "\"\"";
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
