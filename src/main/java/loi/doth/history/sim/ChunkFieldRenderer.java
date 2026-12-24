package loi.doth.history.sim;

import loi.doth.history.engine.ChunkFieldSampler;
import loi.doth.history.engine.ChunkFieldSampler.BiomeBand;
import loi.doth.history.engine.ChunkFieldSampler.BiomeSampler;
import loi.doth.history.engine.SeedUtils;
import loi.doth.history.model.data.WorldTags;
import loi.doth.history.engine.generation.PhonologyGenerator;
import loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle;
import loi.doth.history.engine.generation.PhonologyGenerator.GeneratedWord;
import loi.doth.history.engine.generation.PhonologyGenerator.Phonology;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

public final class ChunkFieldRenderer {

    private static final int ERA_COUNT = 5;
    private static final String[] PALETTE = {
            "#58a6ff", "#f0883e", "#3fb950", "#bc8cff", "#ff7b72", "#39c5cf"
    };

    private record BiomeVisual(String label, String color) {}

    private record CultureAnchor(
            String id,
            String name,
            String ipa,
            BiomeStyle style,
            String color,
            int centerChunkX,
            int centerChunkZ
    ) {}

    private record PolityAnchor(
            String id,
            String name,
            int cultureIdx,
            String color,
            int capitalChunkX,
            int capitalChunkZ,
            int foundedEra,
            int collapsedEra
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

    /** 渲染指定区块视口（1 像素 = 1 区块）为 Visualizer JSON 负载 */
    public static String renderChunkWindowJson(long worldSeed, int ox, int oz, int size, int step, int era) {
        long geoSeed = SeedUtils.getGeoSeed(worldSeed);
        long cultureSeed = SeedUtils.getCultureSeed(worldSeed);
        long politySeed = SeedUtils.getPolitySeed(worldSeed);
        long dungeonSeed = SeedUtils.getDungeonSeed(worldSeed);

        List<CultureAnchor> cultures = createCultures(cultureSeed);
        List<PolityAnchor> polities = createPolities(politySeed, cultures);
        BiomeSampler sampler = ChunkFieldSampler.mockSampler(geoSeed);

        int total = size * size;
        int[] biomeIdx = new int[total];
        int[] cultureIdx = new int[total];
        int[] polityIdx = new int[total];
        int[] siteType = new int[total];

        for (int dz = 0; dz < size; dz++) {
            int cz = oz + dz * step;
            for (int dx = 0; dx < size; dx++) {
                int cx = ox + dx * step;
                int i = dz * size + dx;

                BiomeBand biome = sampler.sampleChunk(cx, cz);
                biomeIdx[i] = biome.ordinal();

                double wx = cx + ChunkFieldSampler.warpCoord(geoSeed, cx, cz, true);
                double wz = cz + ChunkFieldSampler.warpCoord(geoSeed, cx, cz, false);

                int bestC = 0;
                double bestCScore = Double.MAX_VALUE;
                for (int c = 0; c < cultures.size(); c++) {
                    CultureAnchor anchor = cultures.get(c);
                    double dist = Math.hypot(wx - anchor.centerChunkX(), wz - anchor.centerChunkZ());
                    double score = dist * ChunkFieldSampler.biomeCostMultiplier(anchor.style(), biome);
                    if (score < bestCScore) {
                        bestCScore = score;
                        bestC = c;
                    }
                }
                cultureIdx[i] = bestC;

                int bestP = -1;
                double bestPScore = Double.MAX_VALUE;
                for (int p = 0; p < polities.size(); p++) {
                    PolityAnchor pol = polities.get(p);
                    if (era < pol.foundedEra() || (pol.collapsedEra() != -1 && era > pol.collapsedEra())) {
                        continue;
                    }
                    BiomeStyle style = cultures.get(pol.cultureIdx()).style();
                    double expansion = 1.0 + (era - pol.foundedEra()) * 0.28;
                    double dist = Math.hypot(wx - pol.capitalChunkX(), wz - pol.capitalChunkZ());
                    double score = (dist * ChunkFieldSampler.biomeCostMultiplier(style, biome)) / expansion;
                    if (score < bestPScore) {
                        bestPScore = score;
                        bestP = p;
                    }
                }
                polityIdx[i] = bestP;
            }
        }

        BiomeBand[] allBiomes = BiomeBand.values();
        for (int dz = 1; dz < size - 1; dz++) {
            int cz = oz + dz;
            for (int dx = 1; dx < size - 1; dx++) {
                int cx = ox + dx;
                if (Math.floorMod(cx, 8) != 4 || Math.floorMod(cz, 8) != 4) {
                    continue;
                }
                int i = dz * size + dx;
                BiomeBand biome = allBiomes[biomeIdx[i]];
                if (biome == BiomeBand.OCEAN) {
                    continue;
                }
                if ((SeedUtils.derive(dungeonSeed, cx, cz) & 0xFFL) > 72) {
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

        StringBuilder sb = new StringBuilder(total * 10 + 1024);
        sb.append("{\"ox\":").append(ox)
                .append(",\"oz\":").append(oz)
                .append(",\"size\":").append(size)
                .append(",\"era\":").append(era)
                .append(",\"biomesMeta\":[");
        for (int i = 0; i < allBiomes.length; i++) {
            if (i > 0) sb.append(',');
            BiomeVisual vis = BIOME_VISUALS.get(allBiomes[i]);
            sb.append("{\"name\":").append(q(vis.label()))
                    .append(",\"color\":").append(q(vis.color())).append('}');
        }
        sb.append("],\"cultures\":[");
        for (int i = 0; i < cultures.size(); i++) {
            if (i > 0) sb.append(',');
            CultureAnchor c = cultures.get(i);
            sb.append("{\"id\":").append(q(c.id()))
                    .append(",\"name\":").append(q(c.name()))
                    .append(",\"ipa\":").append(q(c.ipa()))
                    .append(",\"style\":").append(q(c.style().name()))
                    .append(",\"color\":").append(q(c.color()))
                    .append(",\"cx\":").append(c.centerChunkX())
                    .append(",\"cz\":").append(c.centerChunkZ()).append('}');
        }
        sb.append("],\"polities\":[");
        for (int i = 0; i < polities.size(); i++) {
            if (i > 0) sb.append(',');
            PolityAnchor p = polities.get(i);
            sb.append("{\"id\":").append(q(p.id()))
                    .append(",\"name\":").append(q(p.name()))
                    .append(",\"color\":").append(q(p.color()))
                    .append(",\"cx\":").append(p.capitalChunkX())
                    .append(",\"cz\":").append(p.capitalChunkZ())
                    .append(",\"founded\":").append(p.foundedEra())
                    .append(",\"collapsed\":").append(p.collapsedEra()).append('}');
        }
        sb.append("],\"b\":");
        appendIntArray(sb, biomeIdx);
        sb.append(",\"c\":");
        appendIntArray(sb, cultureIdx);
        sb.append(",\"p\":");
        appendIntArray(sb, polityIdx);
        sb.append(",\"s\":");
        appendIntArray(sb, siteType);
        sb.append('}');
        return sb.toString();
    }

    private static List<CultureAnchor> createCultures(long cultureSeed) {
        List<CultureAnchor> list = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            long cSeed = SeedUtils.derive(cultureSeed, i, 1L);
            SplittableRandom rand = new SplittableRandom(cSeed);
            String livelihood = WorldTags.LIVELIHOODS.get(rand.nextInt(WorldTags.LIVELIHOODS.size()));
            String motif = WorldTags.ARCH_MOTIFS.get(rand.nextInt(WorldTags.ARCH_MOTIFS.size()));
            BiomeStyle style = WorldTags.toBiomeStyle(livelihood, motif);
            Phonology phonology = PhonologyGenerator.createPhonology(cSeed, style);
            GeneratedWord word = PhonologyGenerator.generateWord(phonology, cSeed ^ 0x1111L, 2);

            int cx = ((i % 2 == 0) ? -42 : 42) + rand.nextInt(25) - 12;
            int cz = ((i < 2) ? -42 : 42) + rand.nextInt(25) - 12;
            list.add(new CultureAnchor("CUL_" + i, word.latin(), word.ipa(), style, PALETTE[i], cx, cz));
        }
        return list;
    }

    private static List<PolityAnchor> createPolities(long politySeed, List<CultureAnchor> cultures) {
        List<PolityAnchor> list = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            long pSeed = SeedUtils.derive(politySeed, i, 2L);
            SplittableRandom rand = new SplittableRandom(pSeed);
            int cIdx = i % cultures.size();
            CultureAnchor c = cultures.get(cIdx);
            int cx = c.centerChunkX() + rand.nextInt(33) - 16;
            int cz = c.centerChunkZ() + rand.nextInt(33) - 16;
            int founded = (i < 3) ? 0 : 1 + rand.nextInt(2);
            int collapsed = (rand.nextDouble() < 0.5) ? Math.min(ERA_COUNT - 1, founded + 1 + rand.nextInt(3)) : -1;
            list.add(new PolityAnchor("POL_" + i, c.name() + "-" + (i + 1), cIdx, PALETTE[i], cx, cz, founded, collapsed));
        }
        return list;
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
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
