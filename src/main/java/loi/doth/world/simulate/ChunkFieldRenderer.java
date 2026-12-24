package loi.doth.world.simulate;

import loi.doth.world.data.Culture;
import loi.doth.world.engine.generation.ChunkFieldSampler.BiomeBand;
import loi.doth.world.engine.generation.PhonologyGenerator;
import loi.doth.world.engine.generation.WorldEvolutionEngine;
import loi.doth.world.engine.generation.WorldGenerator;
import loi.doth.world.engine.generation.WorldGenerator.InitialWindowContext;
import loi.doth.world.data.WorldSpaceSnapshot.WorldGenerationResult;
import loi.doth.world.engine.generation.SeedUtils;
import loi.doth.world.data.Settlement.*;
import loi.doth.world.data.Evolution.*;
import loi.doth.world.data.Phonology.*;
import loi.doth.world.data.Road.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public final class ChunkFieldRenderer {

    private static final String[] PALETTE = {
            "#58a6ff", "#f0883e", "#3fb950", "#bc8cff", "#ff7b72", "#39c5cf",
            "#e3b341", "#a5d6ff", "#ffa657", "#7ee787", "#d2a8ff", "#ff9bce"
    };

    private record BiomeVisual(String label, String color) {}

    private record DisplayEntry(
            SettlementLifecycle lifecycle,
            String name,
            String ipa,
            String color
    ) {}

    private static final Map<BiomeBand, BiomeVisual> BIOME_VISUALS = new EnumMap<>(BiomeBand.class);
    static {
        BIOME_VISUALS.put(BiomeBand.OCEAN, new BiomeVisual("海洋", "#1f4e78"));
        BIOME_VISUALS.put(BiomeBand.COAST, new BiomeVisual("海岸", "#3c7a89"));
        BIOME_VISUALS.put(BiomeBand.DESERT, new BiomeVisual("沙漠", "#c29b48"));
        BIOME_VISUALS.put(BiomeBand.PLAINS, new BiomeVisual("平原", "#5b8c51"));
        BIOME_VISUALS.put(BiomeBand.FOREST, new BiomeVisual("森林", "#33663e"));
        BIOME_VISUALS.put(BiomeBand.MOUNTAINS, new BiomeVisual("山地", "#7c838c"));
        BIOME_VISUALS.put(BiomeBand.ICE_CAVES, new BiomeVisual("冰洞", "#72b5d8"));
    }

    private ChunkFieldRenderer() {}

    /** 渲染无限世界指定区块视口为 Visualizer JSON 负载 */
    public static String renderChunkWindowJson(
            WorldGenerationResult world,
            int ox,
            int oz,
            int size,
            int step,
            int era
    ) {
        long worldSeed = world.archive().getWorldSeed();
        int spanChunks = size * step;

        InitialWindowContext ctx = WorldGenerator.generateInitialWindow(
                worldSeed, ox, oz, spanChunks
        );
        int clampedEra = Math.clamp(era, 0, ctx.eraCount() - 1);

        EvolutionBundle bundle = WorldEvolutionEngine.evolveFromInitialSpace(
                ctx.worldSeed(),
                ctx.sampler(),
                ctx.initialSpace(),
                ctx.eraCount(),
                ctx.settlementParams()
        );
        List<SettlementLifecycle> nearby = bundle.lifecycles();
        Map<String, EvolvedCulture> evolvedCultures = bundle.culturesById();

        Map<String, DisplayEntry> polityDisplayCache = new LinkedHashMap<>();
        Map<String, DisplayEntry> cultureDisplayCache = new LinkedHashMap<>();
        List<DisplayEntry> localCultures = new ArrayList<>();
        Map<String, Integer> cultureIdxMap = new LinkedHashMap<>();
        List<DisplayEntry> localPolities = new ArrayList<>();
        Map<String, Integer> polityIdxMap = new LinkedHashMap<>();

        int total = size * size;
        int[] biomeIdx = new int[total];
        int[] cultureIdx = new int[total];
        int[] polityIdx = new int[total];
        int[] siteType = new int[total];
        int[] heightMilli = new int[total];

        ChunkEraState[] states = new ChunkEraState[total];
        IntStream.range(0, size).parallel().forEach(dz -> {
            int cz = oz + dz * step;
            int rowOffset = dz * size;
            for (int dx = 0; dx < size; dx++) {
                int cx = ox + dx * step;
                states[rowOffset + dx] = WorldEvolutionEngine.sampleEraStateAtChunk(
                        ctx.geoSeed(),
                        ctx.sampler(),
                        nearby,
                        cx,
                        cz,
                        clampedEra,
                        ctx.settlementParams()
                );
            }
        });

        for (int i = 0; i < total; i++) {
            ChunkEraState state = states[i];
            biomeIdx[i] = state.biome().ordinal();

            if (state.culturalPresence() != null) {
                DisplayEntry display = resolveCultureDisplay(
                        state.culturalPresence(), evolvedCultures, cultureDisplayCache
                );
                cultureIdx[i] = registerEntry(
                        state.culturalPresence().point().cultureId(),
                        display,
                        cultureIdxMap,
                        localCultures
                );
            } else {
                cultureIdx[i] = -1;
            }

            if (state.activePolity() != null) {
                DisplayEntry display = resolvePolityDisplay(state.activePolity(), polityDisplayCache);
                polityIdx[i] = registerEntry(
                        state.activePolity().point().polityId(),
                        display,
                        polityIdxMap,
                        localPolities
                );
            } else {
                polityIdx[i] = -1;
            }
            heightMilli[i] = state.elevationMilli();
        }

        BiomeBand[] allBiomes = BiomeBand.values();
        for (int dz = 1; dz < size - 1; dz++) {
            int cz = oz + dz * step;
            for (int dx = 1; dx < size - 1; dx++) {
                int cx = ox + dx * step;
                if (Math.floorMod(cx, 8) != 4 || Math.floorMod(cz, 8) != 4) {
                    continue;
                }
                int i = dz * size + dx;
                BiomeBand biome = allBiomes[biomeIdx[i]];
                if (biome == BiomeBand.OCEAN) {
                    continue;
                }
                if ((SeedUtils.derive(ctx.dungeonSeed(), cx, cz) & 0xFFL) > 48) {
                    continue;
                }
                int pid = polityIdx[i];
                boolean isBorder = pid != -1 && (
                        polityIdx[i - 1] != pid || polityIdx[i + 1] != pid
                                || polityIdx[i - size] != pid || polityIdx[i + size] != pid
                );
                if (biome == BiomeBand.ICE_CAVES) {
                    siteType[i] = 2;
                } else if (biome == BiomeBand.COAST) {
                    siteType[i] = 3;
                } else if (isBorder) {
                    siteType[i] = 1;
                }
            }
        }

        List<DisplayEntry> insideTile = new ArrayList<>();
        for (SettlementLifecycle life : nearby) {
            SettlementPoint sp = life.point();
            if (sp.chunkX() >= ox && sp.chunkX() < ox + spanChunks
                    && sp.chunkZ() >= oz && sp.chunkZ() < oz + spanChunks) {
                insideTile.add(resolvePolityDisplay(life, polityDisplayCache));
            }
        }

        List<EvolvedFigure> activeFigures = bundle.figures().stream()
                .filter(f -> f.era() == clampedEra && polityIdxMap.containsKey(f.polityId()))
                .toList();

        int viewMaxX = ox + spanChunks;
        int viewMaxZ = oz + spanChunks;
        List<RoadSegment> activeRoads = bundle.roadsAt(clampedEra).stream()
                .filter(r -> r.waypoints().size() >= 2)
                .filter(r -> {
                    double rMinX = Double.POSITIVE_INFINITY;
                    double rMinZ = Double.POSITIVE_INFINITY;
                    double rMaxX = Double.NEGATIVE_INFINITY;
                    double rMaxZ = Double.NEGATIVE_INFINITY;
                    for (RoadPoint pt : r.waypoints()) {
                        if (pt.x() < rMinX) rMinX = pt.x();
                        if (pt.z() < rMinZ) rMinZ = pt.z();
                        if (pt.x() > rMaxX) rMaxX = pt.x();
                        if (pt.z() > rMaxZ) rMaxZ = pt.z();
                    }
                    return rMaxX >= ox && rMinX <= viewMaxX
                            && rMaxZ >= oz && rMinZ <= viewMaxZ;
                })
                .toList();

        StringBuilder sb = new StringBuilder(total * 10 + 1024);
        sb.append("{\"ox\":").append(ox)
                .append(",\"oz\":").append(oz)
                .append(",\"size\":").append(size)
                .append(",\"era\":").append(clampedEra)
                .append(",\"eraCount\":").append(ctx.eraCount())
                .append(",\"biomesMeta\":[");
        for (int i = 0; i < allBiomes.length; i++) {
            if (i > 0) sb.append(',');
            BiomeVisual vis = BIOME_VISUALS.get(allBiomes[i]);
            sb.append("{\"name\":").append(q(vis.label()))
                    .append(",\"color\":").append(q(vis.color())).append('}');
        }
        sb.append("],\"cultures\":[");
        for (int i = 0; i < localCultures.size(); i++) {
            if (i > 0) sb.append(',');
            DisplayEntry d = localCultures.get(i);
            SettlementPoint sp = d.lifecycle().point();
            sb.append("{\"id\":").append(q(sp.cultureId()))
                    .append(",\"name\":").append(q(d.name()))
                    .append(",\"ipa\":").append(q(d.ipa()))
                    .append(",\"style\":").append(q(sp.style().name()))
                    .append(",\"color\":").append(q(d.color()))
                    .append(",\"cx\":").append(sp.chunkX())
                    .append(",\"cz\":").append(sp.chunkZ()).append('}');
        }
        sb.append("],\"polities\":[");
        for (int i = 0; i < localPolities.size(); i++) {
            if (i > 0) sb.append(',');
            DisplayEntry d = localPolities.get(i);
            SettlementLifecycle life = d.lifecycle();
            SettlementPoint sp = life.point();
            sb.append("{\"id\":").append(q(sp.polityId()))
                    .append(",\"name\":").append(q(d.name()))
                    .append(",\"color\":").append(q(d.color()))
                    .append(",\"cx\":").append(sp.chunkX())
                    .append(",\"cz\":").append(sp.chunkZ())
                    .append(",\"founded\":").append(life.foundedEra())
                    .append(",\"collapsed\":").append(life.collapsedEra()).append('}');
        }
        sb.append("],\"settlements\":[");
        for (int i = 0; i < insideTile.size(); i++) {
            if (i > 0) sb.append(',');
            DisplayEntry d = insideTile.get(i);
            SettlementLifecycle life = d.lifecycle();
            SettlementPoint sp = life.point();
            sb.append("{\"id\":").append(q(sp.settlementId()))
                    .append(",\"name\":").append(q(d.name()))
                    .append(",\"color\":").append(q(d.color()))
                    .append(",\"cx\":").append(sp.chunkX())
                    .append(",\"cz\":").append(sp.chunkZ())
                    .append(",\"active\":").append(life.isActiveAt(clampedEra))
                    .append(",\"founded\":").append(life.foundedEra()).append('}');
        }
        sb.append("],\"figures\":[");
        for (int i = 0; i < activeFigures.size(); i++) {
            if (i > 0) sb.append(',');
            EvolvedFigure ef = activeFigures.get(i);
            sb.append("{\"era\":").append(ef.era())
                    .append(",\"polityId\":").append(q(ef.polityId()))
                    .append(",\"cultureId\":").append(q(ef.cultureId()))
                    .append(",\"eventType\":").append(q(ef.linkedEventType()))
                    .append(",\"name\":").append(q(ef.figure().nameKey()))
                    .append(",\"title\":").append(q(ef.figure().titleKey())).append('}');
        }
        sb.append("],\"roads\":[");
        for (int i = 0; i < activeRoads.size(); i++) {
            if (i > 0) sb.append(',');
            RoadSegment r = activeRoads.get(i);
            sb.append("{\"id\":").append(q(r.roadId()))
                    .append(",\"from\":").append(q(r.fromSettlementId()))
                    .append(",\"to\":").append(q(r.toSettlementId()))
                    .append(",\"crossPolity\":").append(r.crossPolity())
                    .append(",\"builtEra\":").append(r.builtEra())
                    .append(",\"volume\":").append(r.tradeVolume())
                    .append(",\"points\":[");
            List<RoadPoint> pts = r.waypoints();
            for (int j = 0; j < pts.size(); j++) {
                if (j > 0) sb.append(',');
                RoadPoint pt = pts.get(j);
                sb.append('[').append(pt.x()).append(',').append(pt.z()).append(']');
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

    private static int stablePaletteIndex(String id, int paletteSize) {
        int h = id == null ? 0 : id.hashCode();
        h ^= (h >>> 16);
        h *= 0x7feb352d;
        h ^= (h >>> 15);
        h *= 0x846ca68b;
        h ^= (h >>> 16);
        return Math.floorMod(h, paletteSize);
    }

    private static DisplayEntry resolvePolityDisplay(
            SettlementLifecycle life,
            Map<String, DisplayEntry> cache
    ) {
        SettlementPoint sp = life.point();
        String key = sp.polityId();
        return cache.computeIfAbsent(key, k -> {
            long stableSeed = SeedUtils.mix64(k.hashCode() * 0x9E3779B97F4A7C15L ^ 0xBF58476D1CE4E5B9L);
            CulturePhonology phonology = PhonologyGenerator.createPhonology(stableSeed, sp.style());
            GeneratedWord word = PhonologyGenerator.generateWord(phonology, stableSeed ^ 0x1111L, 2);
            String color = PALETTE[stablePaletteIndex(k, PALETTE.length)];
            return new DisplayEntry(life, word.latin(), word.ipa(), color);
        });
    }

    private static DisplayEntry resolveCultureDisplay(
            SettlementLifecycle life,
            Map<String, EvolvedCulture> evolvedCultures,
            Map<String, DisplayEntry> cache
    ) {
        SettlementPoint sp = life.point();
        String key = sp.cultureId();
        return cache.computeIfAbsent(key, k -> {
            long stableSeed = SeedUtils.mix64(k.hashCode() * 0xD1B54A32D192ED03L ^ 0x94D049BB133111EBL);
            String fallbackColor = PALETTE[stablePaletteIndex(k, PALETTE.length)];
            EvolvedCulture evolved = evolvedCultures.get(k);
            if (evolved != null) {
                Culture culture = evolved.culture();
                GeneratedWord word = PhonologyGenerator.generateWord(culture.phonology(), stableSeed ^ 0x2222L, 2);
                String color = (culture.colorPalette() != null && !culture.colorPalette().isBlank())
                        ? culture.colorPalette()
                        : fallbackColor;
                return new DisplayEntry(life, culture.name(), word.ipa(), color);
            }
            CulturePhonology phonology = PhonologyGenerator.createPhonology(stableSeed, sp.style());
            GeneratedWord word = PhonologyGenerator.generateWord(phonology, stableSeed ^ 0x2222L, 2);
            return new DisplayEntry(life, word.latin(), word.ipa(), fallbackColor);
        });
    }

    private static int registerEntry(
            String id,
            DisplayEntry display,
            Map<String, Integer> idxMap,
            List<DisplayEntry> list
    ) {
        return idxMap.computeIfAbsent(id, k -> {
            list.add(display);
            return list.size() - 1;
        });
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
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
