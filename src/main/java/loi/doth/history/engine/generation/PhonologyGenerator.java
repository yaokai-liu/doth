package loi.doth.history.engine.generation;

import loi.doth.history.engine.SeedUtils;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

public final class PhonologyGenerator {

    /** 音素音色标签，用于按群系与生计加权 */
    public enum ToneTag {
        FRONT_HIGH,   // 前高元音（清亮、冷冽）
        BACK_LOW,     // 后低元音（厚重、干燥）
        SIBILANT,     // 清擦音 / 咝音（风雪、冰裂感）
        GUTTERAL,     // 小舌 / 软腭 / 喉音（砂砾、古碑感）
        LIQUID_NASAL  // 边音 / 鼻音（海风、河谷感）
    }

    /** 群系/文化音色预设 */
    public enum BiomeStyle {
        ICE_CAVE(Map.of(
                ToneTag.FRONT_HIGH, 4.5,
                ToneTag.SIBILANT, 4.0,
                ToneTag.LIQUID_NASAL, 1.5,
                ToneTag.BACK_LOW, 0.4,
                ToneTag.GUTTERAL, 0.5
        )),
        DESERT(Map.of(
                ToneTag.BACK_LOW, 4.5,
                ToneTag.GUTTERAL, 4.0,
                ToneTag.SIBILANT, 1.2,
                ToneTag.FRONT_HIGH, 0.4,
                ToneTag.LIQUID_NASAL, 0.7
        )),
        MARITIME(Map.of(
                ToneTag.LIQUID_NASAL, 4.2,
                ToneTag.FRONT_HIGH, 2.5,
                ToneTag.SIBILANT, 1.8,
                ToneTag.BACK_LOW, 1.2,
                ToneTag.GUTTERAL, 0.5
        )),
        NEUTRAL(Map.of());

        private final Map<ToneTag, Double> weights;

        BiomeStyle(Map<ToneTag, Double> weights) {
            this.weights = weights;
        }

        public double weightFor(Set<ToneTag> tags) {
            double score = 1.0;
            for (ToneTag tag : tags) {
                score *= weights.getOrDefault(tag, 1.0);
            }
            return score;
        }
    }

    /** 单个音素：Unicode IPA 符号、可读转写、元辅音标记与音色标签 */
    public record Phoneme(String ipa, String latin, boolean vowel, Set<ToneTag> tags) {}

    /** 某个文化专属的音系 */
    public record Phonology(BiomeStyle style, List<Phoneme> consonants, List<Phoneme> vowels) {}

    /** 生成结果：同时保留 IPA 读音和游戏内拼写 */
    public record GeneratedWord(String ipa, String latin) {}

    private static final String[] SYLLABLE_PATTERNS = {"CV", "CV", "CVC", "VC"};

    // 精选基础音素（保证可读转写准确，优先进入总池）
    private static final List<Phoneme> CURATED_PHONEMES = List.of(
            phoneme("p", "p", false),
            phoneme("t", "t", false),
            phoneme("k", "k", false, ToneTag.GUTTERAL),
            phoneme("b", "b", false),
            phoneme("d", "d", false),
            phoneme("g", "g", false, ToneTag.GUTTERAL),
            phoneme("m", "m", false, ToneTag.LIQUID_NASAL),
            phoneme("n", "n", false, ToneTag.LIQUID_NASAL),
            phoneme("s", "s", false, ToneTag.SIBILANT),
            phoneme("z", "z", false, ToneTag.SIBILANT),
            phoneme("f", "f", false, ToneTag.SIBILANT),
            phoneme("v", "v", false),
            phoneme("l", "l", false, ToneTag.LIQUID_NASAL),
            phoneme("ŋ", "ng", false, ToneTag.LIQUID_NASAL, ToneTag.GUTTERAL), // ŋ
            phoneme("ɲ", "ny", false, ToneTag.LIQUID_NASAL),                   // ɲ
            phoneme("ɹ", "r", false, ToneTag.LIQUID_NASAL),                    // ɹ
            phoneme("ʁ", "rh", false, ToneTag.GUTTERAL),                       // ʁ
            phoneme("ʃ", "sh", false, ToneTag.SIBILANT),                       // ʃ
            phoneme("ʒ", "zh", false, ToneTag.SIBILANT),                       // ʒ
            phoneme("θ", "th", false, ToneTag.SIBILANT),                       // θ
            phoneme("ð", "dh", false, ToneTag.SIBILANT),                       // ð
            phoneme("ɬ", "hl", false, ToneTag.SIBILANT, ToneTag.LIQUID_NASAL), // ɬ
            phoneme("a", "a", true, ToneTag.BACK_LOW),
            phoneme("e", "e", true, ToneTag.FRONT_HIGH),
            phoneme("i", "i", true, ToneTag.FRONT_HIGH),
            phoneme("o", "o", true, ToneTag.BACK_LOW),
            phoneme("u", "u", true, ToneTag.BACK_LOW),
            phoneme("ɑ", "aa", true, ToneTag.BACK_LOW),   // ɑ
            phoneme("ɔ", "o", true, ToneTag.BACK_LOW),    // ɔ
            phoneme("ə", "e", true),                      // ə
            phoneme("ɛ", "eh", true, ToneTag.FRONT_HIGH), // ɛ
            phoneme("ɪ", "i", true, ToneTag.FRONT_HIGH),  // ɪ
            phoneme("ʊ", "u", true, ToneTag.BACK_LOW),    // ʊ
            phoneme("æ", "ae", true, ToneTag.FRONT_HIGH)  // æ
    );

    private static final List<Phoneme> CONSONANT_POOL;
    private static final List<Phoneme> VOWEL_POOL;

    static {
        Map<String, Phoneme> merged = new LinkedHashMap<>();
        for (Phoneme p : CURATED_PHONEMES) {
            merged.put(p.ipa(), p);
        }
        // 自动扫描 Unicode IPA 扩展区补充音素
        for (int cp = 0x0250; cp <= 0x1DBF; cp++) {
            if (!isIpaCodePoint(cp)) {
                continue;
            }
            Phoneme scanned = classifyUnicodeIpa(cp);
            if (scanned != null) {
                merged.putIfAbsent(scanned.ipa(), scanned);
            }
        }

        List<Phoneme> consonants = new ArrayList<>();
        List<Phoneme> vowels = new ArrayList<>();
        for (Phoneme p : merged.values()) {
            if (p.vowel()) {
                vowels.add(p);
            } else {
                consonants.add(p);
            }
        }
        CONSONANT_POOL = List.copyOf(consonants);
        VOWEL_POOL = List.copyOf(vowels);
    }

    private PhonologyGenerator() {}

    /** 根据文化种子和群系音色预设抽取专属元辅音集合 */
    public static Phonology createPhonology(long cultureSeed, BiomeStyle style) {
        SplittableRandom rand = new SplittableRandom(SeedUtils.mix64(cultureSeed ^ 0x517CC1B727220A95L));
        int consonantCount = 7 + rand.nextInt(4); // 7..10 个辅音
        int vowelCount = 4 + rand.nextInt(3);     // 4..6 个元音
        return new Phonology(
                style,
                weightedSample(CONSONANT_POOL, consonantCount, style, rand),
                weightedSample(VOWEL_POOL, vowelCount, style, rand)
        );
    }

    /** 按文化音系生成指定音节数的词 */
    public static GeneratedWord generateWord(Phonology phonology, long wordSeed, int syllables) {
        SplittableRandom rand = new SplittableRandom(SeedUtils.mix64(wordSeed));
        StringBuilder ipa = new StringBuilder("/");
        StringBuilder latin = new StringBuilder();

        for (int s = 0; s < syllables; s++) {
            if (s > 0) {
                ipa.append('.');
            }
            String pattern = SYLLABLE_PATTERNS[rand.nextInt(SYLLABLE_PATTERNS.length)];
            for (int i = 0; i < pattern.length(); i++) {
                Phoneme p = pattern.charAt(i) == 'C'
                        ? phonology.consonants().get(rand.nextInt(phonology.consonants().size()))
                        : phonology.vowels().get(rand.nextInt(phonology.vowels().size()));
                ipa.append(p.ipa());
                latin.append(p.latin());
            }
        }
        ipa.append('/');

        String capitalized = latin.isEmpty()
                ? ""
                : Character.toUpperCase(latin.charAt(0)) + latin.substring(1);
        return new GeneratedWord(ipa.toString(), capitalized);
    }

    /** 校验码位是否落在常见 Unicode 音标区 */
    public static boolean isIpaCodePoint(int cp) {
        return (cp >= 0x0250 && cp <= 0x02AF)  // IPA Extensions
                || (cp >= 0x1D00 && cp <= 0x1D7F)  // Phonetic Extensions
                || (cp >= 0x1D80 && cp <= 0x1DBF); // Phonetic Extensions Supplement
    }

    /** 基于 Character.getName(cp) 自动过滤修饰符/变音符并分类元辅音与音色标签 */
    private static Phoneme classifyUnicodeIpa(int cp) {
        int type = Character.getType(cp);
        if (type != Character.LOWERCASE_LETTER && type != Character.OTHER_LETTER) {
            return null;
        }
        String name = Character.getName(cp);
        if (name == null
                || name.contains("MODIFIER")
                || name.contains("COMBINING")
                || name.contains("SUBSCRIPT")
                || name.contains("SUPERSCRIPT")
                || name.contains("WITH MIDDLE TILDE")) {
            return null;
        }

        boolean vowel = name.contains("VOWEL")
                || name.contains("SCHWA")
                || name.contains("EPSILON")
                || name.contains("UPSILON")
                || name.contains("ALPHA")
                || name.contains("OMEGA")
                || name.contains("RAMSHORN")
                || name.contains("OPEN O")
                || name.contains("TURNED A");

        Set<ToneTag> tags = EnumSet.noneOf(ToneTag.class);
        if (vowel) {
            if (name.contains("I") || name.contains("E") || name.contains("EPSILON")) {
                tags.add(ToneTag.FRONT_HIGH);
            }
            if (name.contains("ALPHA") || name.contains("OPEN O") || name.contains("UPSILON") || name.contains("OMEGA")) {
                tags.add(ToneTag.BACK_LOW);
            }
        } else {
            if (name.contains("ESH") || name.contains("EZH") || name.contains("FRICATIVE") || name.contains("BELT")) {
                tags.add(ToneTag.SIBILANT);
            }
            if (name.contains("UVULAR") || name.contains("GLOTTAL") || name.contains("PHARYNGEAL") || name.contains("VELAR")) {
                tags.add(ToneTag.GUTTERAL);
            }
            if (name.contains("NASAL") || name.contains("LATERAL") || name.contains("ENG") || name.contains("NY")) {
                tags.add(ToneTag.LIQUID_NASAL);
            }
        }

        String symbol = new String(Character.toChars(cp));
        String fallbackLatin = deriveFallbackLatin(name, vowel);
        return new Phoneme(symbol, fallbackLatin, vowel, tags.isEmpty() ? Set.of() : Set.copyOf(tags));
    }

    /** 为自动扫描到的扩展音标生成基础 ASCII 近似转写 */
    private static String deriveFallbackLatin(String unicodeName, boolean vowel) {
        String[] tokens = unicodeName.split("\\s+");
        String last = tokens[tokens.length - 1].toLowerCase(Locale.ROOT);
        String lettersOnly = last.replaceAll("[^a-z]", "");
        if (lettersOnly.isEmpty()) {
            return vowel ? "a" : "k";
        }
        return lettersOnly.substring(0, Math.min(2, lettersOnly.length()));
    }

    /** 无放回加权抽样（按群系音色权重倾向性抽取） */
    private static List<Phoneme> weightedSample(
            List<Phoneme> pool,
            int count,
            BiomeStyle style,
            SplittableRandom rand
    ) {
        List<Phoneme> remaining = new ArrayList<>(pool);
        List<Phoneme> chosen = new ArrayList<>(count);

        while (chosen.size() < count && !remaining.isEmpty()) {
            double totalWeight = 0.0;
            for (Phoneme p : remaining) {
                totalWeight += style.weightFor(p.tags());
            }
            double roll = rand.nextDouble() * totalWeight;
            int pickedIndex = remaining.size() - 1;
            for (int i = 0; i < remaining.size(); i++) {
                roll -= style.weightFor(remaining.get(i).tags());
                if (roll <= 0.0) {
                    pickedIndex = i;
                    break;
                }
            }
            chosen.add(remaining.remove(pickedIndex));
        }
        return List.copyOf(chosen);
    }

    private static Phoneme phoneme(String ipa, String latin, boolean vowel, ToneTag... tags) {
        return new Phoneme(ipa, latin, vowel, tags.length == 0 ? Set.of() : Set.of(tags));
    }
}
