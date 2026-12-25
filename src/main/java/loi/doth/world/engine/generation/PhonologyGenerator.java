package loi.doth.world.engine.generation;

import loi.doth.world.data.Culture.AccentProfile;
import loi.doth.world.data.Culture.CulturePhonology;
import loi.doth.world.data.Culture.GeneratedWord;
import loi.doth.world.data.Culture.Phoneme;
import loi.doth.world.data.Culture.StyleGroup;
import loi.doth.world.data.Culture.VowelHarmony;
import loi.doth.world.data.Terrain.AreaField;
import loi.doth.world.data.Terrain.BiomeBand;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

public final class PhonologyGenerator {

    private static final List<Phoneme> CONSONANTS = List.of(
            c("p", "p", false, false, false, false),
            c("t", "t", true, false, false, false),
            c("k", "k", true, false, false, true),
            c("b", "b", false, false, false, false),
            c("d", "d", false, false, false, false),
            c("g", "g", false, false, false, true),
            c("m", "m", true, true, false, false),
            c("n", "n", true, true, false, false),
            c("ŋ", "ng", true, true, false, true),
            c("ɲ", "ny", false, true, false, false),
            c("l", "l", true, true, false, false),
            c("ɹ", "r", true, true, false, false),
            c("ʁ", "rh", false, false, false, true),
            c("s", "s", true, false, true, false),
            c("z", "z", true, false, true, false),
            c("f", "f", false, false, true, false),
            c("v", "v", false, false, true, false),
            c("ʃ", "sh", true, false, true, false),
            c("ʒ", "zh", false, false, true, false),
            c("θ", "th", false, false, true, false),
            c("ð", "dh", false, false, true, false),
            c("ɬ", "hl", false, true, true, false),
            c("h", "h", false, false, false, true)
    );

    private static final List<Phoneme> VOWELS = List.of(
            v("i", "i", VowelHarmony.FRONT),
            v("e", "e", VowelHarmony.FRONT),
            v("ɛ", "eh", VowelHarmony.FRONT),
            v("æ", "ae", VowelHarmony.FRONT),
            v("a", "a", VowelHarmony.NEUTRAL),
            v("ə", "e", VowelHarmony.NEUTRAL),
            v("u", "u", VowelHarmony.BACK),
            v("o", "o", VowelHarmony.BACK),
            v("ɔ", "oa", VowelHarmony.BACK),
            v("ɑ", "aa", VowelHarmony.BACK)
    );

    private PhonologyGenerator() {
    }

    public static StyleGroup styleOf(BiomeBand biome) {
        return switch (biome) {
            case OCEAN, COAST -> StyleGroup.MARITIME;
            case DESERT, STEPPE -> StyleGroup.ARID;
            case TUNDRA, TAIGA, ICE_CAVES -> StyleGroup.BOREAL;
            case MOUNTAINS, VOLCANIC -> StyleGroup.HIGHLAND;
            case PLAINS, FOREST -> StyleGroup.TEMPERATE;
        };
    }

    public static CulturePhonology createPhonology(long cultureSeed, StyleGroup style) {
        SplittableRandom rand = new SplittableRandom(mix64(cultureSeed ^ 0x517CC1B727220A95L));
        int onsetCount = 8 + rand.nextInt(4); // 8..11 个声母
        int vowelCount = 4 + rand.nextInt(3); // 4..6 个元音

        List<Phoneme> onsets = sampleConsonants(onsetCount, style, rand);
        List<Phoneme> codas = new ArrayList<>();
        for (Phoneme p : onsets) {
            if (p.codaAllowed()) {
                codas.add(p);
            }
        }
        if (codas.isEmpty()) {
            codas.add(CONSONANTS.get(7)); // 兜底保留 n
        }

        VowelHarmony harmony = switch (style) {
            case MARITIME, TEMPERATE -> rand.nextDouble() < 0.65 ? VowelHarmony.FRONT : VowelHarmony.NEUTRAL;
            case HIGHLAND, BOREAL -> rand.nextDouble() < 0.65 ? VowelHarmony.BACK : VowelHarmony.NEUTRAL;
            case ARID -> VowelHarmony.NEUTRAL;
        };
        List<Phoneme> vowels = sampleVowels(vowelCount, harmony, rand);
        double closedChance = switch (style) {
            case MARITIME -> 0.24;
            case TEMPERATE -> 0.32;
            case ARID -> 0.40;
            case BOREAL -> 0.44;
            case HIGHLAND -> 0.48;
        };

        return new CulturePhonology(
                style,
                harmony,
                List.copyOf(onsets),
                List.copyOf(codas),
                List.copyOf(vowels),
                closedChance
        );
    }

    /** 文化分化或升格民族时的历时音变（保留亲缘关系同时产生读音漂移） */
    public static CulturePhonology evolvePhonology(CulturePhonology parent, long shiftSeed) {
        SplittableRandom rand = new SplittableRandom(mix64(shiftSeed ^ 0x94D049BB133111EBL));
        List<Phoneme> nextOnsets = new ArrayList<>(parent.onsets().size());
        for (Phoneme p : parent.onsets()) {
            if (rand.nextDouble() < 0.18) {
                nextOnsets.add(leniteConsonant(p));
            } else {
                nextOnsets.add(p);
            }
        }
        List<Phoneme> nextCodas = new ArrayList<>();
        for (Phoneme p : nextOnsets) {
            if (p.codaAllowed() && !nextCodas.contains(p)) {
                nextCodas.add(p);
            }
        }
        if (nextCodas.isEmpty()) {
            nextCodas.addAll(parent.codas());
        }
        return new CulturePhonology(
                parent.style(),
                parent.dominantHarmony(),
                List.copyOf(nextOnsets),
                List.copyOf(nextCodas),
                parent.vowels(),
                Math.clamp(parent.closedSyllableChance() + (rand.nextDouble() - 0.5) * 0.10, 0.15, 0.60)
        );
    }

    /** 按音节合法性、元音和谐与跨音节同化生成单词 */
    public static GeneratedWord generateWord(CulturePhonology phonology, long wordSeed, int syllables) {
        int count = Math.max(1, syllables);
        SplittableRandom rand = new SplittableRandom(mix64(wordSeed));

        // 单词级和谐锁：避免同一词里前高与后低元音剧烈跳变
        VowelHarmony wordHarmony = phonology.dominantHarmony() == VowelHarmony.NEUTRAL
                ? (rand.nextBoolean() ? VowelHarmony.FRONT : VowelHarmony.BACK)
                : phonology.dominantHarmony();

        StringBuilder ipa = new StringBuilder();
        StringBuilder latin = new StringBuilder();
        Phoneme prevCoda = null;

        for (int s = 0; s < count; s++) {
            if (s > 0) {
                ipa.append('.');
            }
            boolean hasOnset = (s == 0 && rand.nextDouble() < 0.85) || (s > 0 && prevCoda == null) || rand.nextDouble() < 0.90;
            Phoneme onset = null;
            if (hasOnset) {
                onset = pickCompatibleOnset(phonology.onsets(), prevCoda, rand);
                // 鼻音韵尾在双唇塞音前同化为 m
                if (prevCoda != null && "n".equals(prevCoda.ipa())
                        && ("p".equals(onset.ipa()) || "b".equals(onset.ipa()))) {
                    replaceTail(ipa, latin, prevCoda, CONSONANTS.get(6));
                }
                ipa.append(onset.ipa());
                latin.append(onset.latin());
            }

            Phoneme vowel = pickHarmoniousVowel(phonology.vowels(), wordHarmony, rand);
            ipa.append(vowel.ipa());
            latin.append(vowel.latin());

            boolean hasCoda = rand.nextDouble() < phonology.closedSyllableChance();
            if (hasCoda) {
                Phoneme coda = phonology.codas().get(rand.nextInt(phonology.codas().size()));
                ipa.append(coda.ipa());
                latin.append(coda.latin());
                prevCoda = coda;
            } else {
                prevCoda = null;
            }
        }

        String word = latin.isEmpty()
                ? ""
                : Character.toUpperCase(latin.charAt(0)) + latin.substring(1);
        return new GeneratedWord("/" + ipa + "/", word);
    }

    private static Phoneme pickCompatibleOnset(
            List<Phoneme> onsets,
            Phoneme prevCoda,
            SplittableRandom rand
    ) {
        for (int attempt = 0; attempt < 6; attempt++) {
            Phoneme cand = onsets.get(rand.nextInt(onsets.size()));
            if (prevCoda == null) {
                return cand;
            }
            // 禁止同辅音连撞与双擦音硬撞
            if (!cand.ipa().equals(prevCoda.ipa()) && !(prevCoda.sibilant() && cand.sibilant())) {
                return cand;
            }
        }
        return onsets.get(0);
    }

    private static Phoneme pickHarmoniousVowel(
            List<Phoneme> vowels,
            VowelHarmony target,
            SplittableRandom rand
    ) {
        List<Phoneme> matching = new ArrayList<>(vowels.size());
        for (Phoneme v : vowels) {
            if (v.harmony() == target || v.harmony() == VowelHarmony.NEUTRAL) {
                matching.add(v);
            }
        }
        List<Phoneme> pool = matching.isEmpty() ? vowels : matching;
        return pool.get(rand.nextInt(pool.size()));
    }

    private static Phoneme leniteConsonant(Phoneme p) {
        return switch (p.ipa()) {
            case "p" -> CONSONANTS.get(15); // p -> f
            case "t" -> CONSONANTS.get(19); // t -> θ
            case "k" -> CONSONANTS.get(22); // k -> h
            case "b" -> CONSONANTS.get(16); // b -> v
            case "d" -> CONSONANTS.get(20); // d -> ð
            case "s" -> CONSONANTS.get(14); // s -> z
            default -> p;
        };
    }

    private static void replaceTail(
            StringBuilder ipa,
            StringBuilder latin,
            Phoneme oldTail,
            Phoneme newTail
    ) {
        int dot = ipa.lastIndexOf(".");
        int ipaTailEnd = dot >= 0 ? dot : ipa.length();
        int ipaStart = ipaTailEnd - oldTail.ipa().length();
        if (ipaStart >= 0) {
            ipa.replace(ipaStart, ipaTailEnd, newTail.ipa());
        }
        int latStart = latin.length() - oldTail.latin().length();
        if (latStart >= 0) {
            latin.replace(latStart, latin.length(), newTail.latin());
        }
    }

    private static List<Phoneme> sampleConsonants(
            int count,
            StyleGroup style,
            SplittableRandom rand
    ) {
        List<Phoneme> rem = new ArrayList<>(CONSONANTS);
        List<Phoneme> out = new ArrayList<>(count);
        while (out.size() < count && !rem.isEmpty()) {
            double total = 0.0;
            for (Phoneme p : rem) {
                total += consonantWeight(p, style);
            }
            double roll = rand.nextDouble() * total;
            int pick = rem.size() - 1;
            for (int i = 0; i < rem.size(); i++) {
                roll -= consonantWeight(rem.get(i), style);
                if (roll <= 0.0) {
                    pick = i;
                    break;
                }
            }
            out.add(rem.remove(pick));
        }
        return out;
    }

    private static double consonantWeight(Phoneme p, StyleGroup style) {
        return switch (style) {
            case MARITIME -> p.sonorant() ? 2.2 : (p.guttural() ? 0.5 : 1.0);
            case HIGHLAND -> p.guttural() ? 2.4 : (p.sonorant() ? 0.8 : 1.1);
            case ARID -> p.sibilant() ? 2.1 : (p.guttural() ? 1.5 : 0.9);
            case BOREAL -> (p.guttural() || p.sibilant()) ? 1.8 : 0.9;
            case TEMPERATE -> p.sonorant() ? 1.6 : 1.1;
        };
    }

    private static List<Phoneme> sampleVowels(
            int count,
            VowelHarmony harmony,
            SplittableRandom rand
    ) {
        List<Phoneme> rem = new ArrayList<>(VOWELS);
        List<Phoneme> out = new ArrayList<>(count);
        while (out.size() < count && !rem.isEmpty()) {
            double total = 0.0;
            for (Phoneme v : rem) {
                total += (v.harmony() == harmony || v.harmony() == VowelHarmony.NEUTRAL) ? 2.2 : 0.7;
            }
            double roll = rand.nextDouble() * total;
            int pick = rem.size() - 1;
            for (int i = 0; i < rem.size(); i++) {
                Phoneme v = rem.get(i);
                roll -= (v.harmony() == harmony || v.harmony() == VowelHarmony.NEUTRAL) ? 2.2 : 0.7;
                if (roll <= 0.0) {
                    pick = i;
                    break;
                }
            }
            out.add(rem.remove(pick));
        }
        return out;
    }

    private static Phoneme c(
            String ipa,
            String latin,
            boolean codaAllowed,
            boolean sonorant,
            boolean sibilant,
            boolean guttural
    ) {
        return new Phoneme(ipa, latin, false, codaAllowed, sonorant, sibilant, guttural, VowelHarmony.NEUTRAL);
    }

    private static Phoneme v(String ipa, String latin, VowelHarmony harmony) {
        return new Phoneme(ipa, latin, true, false, true, false, false, harmony);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 围绕文化中心按 5x5 网格（步进 16 chunk）采样地形，生成连续口音特征 */
    public static AccentProfile sampleAccentFromTerrain(
            long geoSeed,
            double geoTime,
            int centerChunkX,
            int centerChunkZ
    ) {
        double elevSum = 0.0;
        double minElev = Double.POSITIVE_INFINITY;
        double maxElev = Double.NEGATIVE_INFINITY;
        double tempSum = 0.0;
        double moistSum = 0.0;
        int coastHits = 0;
        int samples = 0;

        BiomeBand[] bands = BiomeBand.values();
        int step = 16;
        for (int dz = -2; dz <= 2; dz++) {
            int cz = centerChunkZ + dz * step;
            int az = Math.floorDiv(cz, TerrainSimulator.AREA_SIZE);
            int lz = Math.floorMod(cz, TerrainSimulator.AREA_SIZE);
            for (int dx = -2; dx <= 2; dx++) {
                int cx = centerChunkX + dx * step;
                int ax = Math.floorDiv(cx, TerrainSimulator.AREA_SIZE);
                int lx = Math.floorMod(cx, TerrainSimulator.AREA_SIZE);
                AreaField field = TerrainSimulator.getOrComputeArea(geoSeed, ax, az, geoTime);
                int idx = field.index(lx, lz);
                double e = field.elevMilli()[idx] / 1000.0;
                elevSum += e;
                if (e < minElev) {
                    minElev = e;
                }
                if (e > maxElev) {
                    maxElev = e;
                }
                tempSum += field.temp()[idx];
                moistSum += field.moisture()[idx];
                BiomeBand b = bands[field.biomeOrdinals()[idx] & 0xFF];
                if (b == BiomeBand.COAST || b == BiomeBand.OCEAN) {
                    coastHits++;
                }
                samples++;
            }
        }

        double meanElev = elevSum / samples;
        double relief = Math.max(0.0, maxElev - minElev);
        double meanTemp = tempSum / samples;
        double meanMoist = moistSum / samples;
        double coastShare = coastHits / (double) samples;

        // 高海拔与陡峭起伏强化闭音节与喉音；干燥与低温强化擦音；湿润与临海强化响音流音
        double closedBias = Math.clamp(meanElev * 0.22 + relief * 0.28 - coastShare * 0.16, -0.18, 0.24);
        double gutturalBias = Math.max(-0.4, meanElev * 1.1 + relief * 1.4);
        double sibilantBias = Math.max(-0.4, (0.5 - meanMoist) * 1.3 + Math.max(0.0, -meanTemp) * 0.8);
        double sonorantBias = Math.max(-0.4, meanMoist * 0.9 + coastShare * 1.1 - relief * 0.6);

        return new AccentProfile(
                meanElev,
                relief,
                meanTemp,
                meanMoist,
                coastShare,
                closedBias,
                gutturalBias,
                sibilantBias,
                sonorantBias
        );
    }

    /** 结合地形采样口音构建文化音系 */
    public static CulturePhonology createPhonology(
            long cultureSeed,
            StyleGroup style,
            AccentProfile accent
    ) {
        CulturePhonology base = createPhonology(cultureSeed, style);
        if (accent == null) {
            return base;
        }
        SplittableRandom rand = new SplittableRandom(mix64(cultureSeed ^ 0xA4CE11700001L));
        List<Phoneme> accentOnsets = new ArrayList<>(CONSONANTS.size());
        List<Phoneme> rem = new ArrayList<>(CONSONANTS);
        int targetCount = base.onsets().size();
        while (accentOnsets.size() < targetCount && !rem.isEmpty()) {
            double total = 0.0;
            for (Phoneme p : rem) {
                total += Math.max(0.15, consonantWeight(p, style)
                        + (p.guttural() ? accent.gutturalBias() : 0.0)
                        + (p.sibilant() ? accent.sibilantBias() : 0.0)
                        + (p.sonorant() ? accent.sonorantBias() : 0.0));
            }
            double roll = rand.nextDouble() * total;
            int pick = rem.size() - 1;
            for (int i = 0; i < rem.size(); i++) {
                Phoneme p = rem.get(i);
                roll -= Math.max(0.15, consonantWeight(p, style)
                        + (p.guttural() ? accent.gutturalBias() : 0.0)
                        + (p.sibilant() ? accent.sibilantBias() : 0.0)
                        + (p.sonorant() ? accent.sonorantBias() : 0.0));
                if (roll <= 0.0) {
                    pick = i;
                    break;
                }
            }
            accentOnsets.add(rem.remove(pick));
        }

        List<Phoneme> accentCodas = new ArrayList<>();
        for (Phoneme p : accentOnsets) {
            if (p.codaAllowed()) {
                accentCodas.add(p);
            }
        }
        if (accentCodas.isEmpty()) {
            accentCodas.addAll(base.codas());
        }
        double closedChance = Math.clamp(base.closedSyllableChance() + accent.closedSyllableBias(), 0.12, 0.65);
        return new CulturePhonology(
                style,
                base.dominantHarmony(),
                List.copyOf(accentOnsets),
                List.copyOf(accentCodas),
                base.vowels(),
                closedChance
        );
    }
}
