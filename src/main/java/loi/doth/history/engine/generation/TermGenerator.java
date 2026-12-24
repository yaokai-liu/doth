package loi.doth.history.engine.generation;

import loi.doth.history.engine.SeedUtils;
import loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle;
import loi.doth.history.engine.generation.PhonologyGenerator.GeneratedWord;
import loi.doth.history.engine.generation.PhonologyGenerator.Phonology;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

public final class TermGenerator {

    public enum Category {
        TITLE,    // 官职 / 身份
        SITE,     // 建筑 / 副本场所
        RELIC,    // 器物 / 遗物
        CALAMITY, // 灾厄 / 历史转折
        DEITY     // 神明 / 崇拜对象
    }

    /** 单个最小语素（键 + 目标语言词义） */
    public record Morpheme(String key, String zhGloss, String enGloss) {}

    /** 生成后的文化专属复合术语 */
    public record GeneratedTerm(
            String termKey,
            Category category,
            String modifierKey,
            String headKey,
            GeneratedWord word,
            String zhGloss,
            String enGloss
    ) {}

    private static final Map<BiomeStyle, List<Morpheme>> MODIFIERS_BY_STYLE = Map.of(
            BiomeStyle.ICE_CAVE, List.of(
                    new Morpheme("frost", "永冻", "Frost"),
                    new Morpheme("rime", "霜裂", "Rime"),
                    new Morpheme("glacier", "冰渊", "Glacier"),
                    new Morpheme("pale", "苍白", "Pale")
            ),
            BiomeStyle.DESERT, List.of(
                    new Morpheme("drought", "长旱", "Drought"),
                    new Morpheme("dune", "流沙", "Dune"),
                    new Morpheme("ochre", "赤砂", "Ochre"),
                    new Morpheme("sun", "烈日", "Sun")
            ),
            BiomeStyle.MARITIME, List.of(
                    new Morpheme("tide", "涌潮", "Tide"),
                    new Morpheme("brine", "咸雾", "Brine"),
                    new Morpheme("abyss", "深澜", "Abyss"),
                    new Morpheme("drift", "漂流", "Drift")
            ),
            BiomeStyle.NEUTRAL, List.of(
                    new Morpheme("dust", "尘封", "Dust"),
                    new Morpheme("amber", "琥珀", "Amber"),
                    new Morpheme("ash", "余烬", "Ash"),
                    new Morpheme("silent", "静默", "Silent")
            )
    );

    private static final List<Morpheme> SHARED_MODIFIERS = List.of(
            new Morpheme("elder", "古", "Elder"),
            new Morpheme("sealed", "封印", "Sealed"),
            new Morpheme("sunken", "沉没", "Sunken"),
            new Morpheme("hollow", "空蚀", "Hollow")
    );

    private static final Map<Category, List<Morpheme>> HEADS_BY_CATEGORY = Map.of(
            Category.TITLE, List.of(
                    new Morpheme("warden", "守望者", "Warden"),
                    new Morpheme("sealer", "司钥", "Sealer"),
                    new Morpheme("chronicler", "史官", "Chronicler"),
                    new Morpheme("envoy", "使节", "Envoy")
            ),
            Category.SITE, List.of(
                    new Morpheme("vault", "秘库", "Vault"),
                    new Morpheme("archive", "档案室", "Archive"),
                    new Morpheme("spire", "尖塔", "Spire"),
                    new Morpheme("sanctum", "圣所", "Sanctum")
            ),
            Category.RELIC, List.of(
                    new Morpheme("hourglass", "沙漏", "Hourglass"),
                    new Morpheme("scroll", "卷轴", "Scroll"),
                    new Morpheme("sigil", "印记", "Sigil"),
                    new Morpheme("astrolabe", "星盘", "Astrolabe")
            ),
            Category.CALAMITY, List.of(
                    new Morpheme("collapse", "崩解", "Collapse"),
                    new Morpheme("eclipse", "蚀变", "Eclipse"),
                    new Morpheme("deluge", "浩劫", "Deluge"),
                    new Morpheme("silence", "死寂", "Silence")
            ),
            Category.DEITY, List.of(
                    new Morpheme("spirit", "巨灵", "Spirit"),
                    new Morpheme("weaver", "织时者", "Weaver"),
                    new Morpheme("watcher", "凝视者", "Watcher"),
                    new Morpheme("keeper", "牧者", "Keeper")
            )
    );

    private TermGenerator() {}

    /** 为指定文化按群系风格动态生成一整套复合术语表 */
    public static Map<String, GeneratedTerm> generateCultureTerms(
            long cultureSeed,
            Phonology phonology,
            int perCategory
    ) {
        SplittableRandom rand = new SplittableRandom(SeedUtils.mix64(cultureSeed ^ 0x3C6EF372FE94F82BL));

        List<Morpheme> modifierPool = new ArrayList<>();
        modifierPool.addAll(MODIFIERS_BY_STYLE.getOrDefault(phonology.style(), List.of()));
        modifierPool.addAll(SHARED_MODIFIERS);

        // 先给每个基础语素分配唯一单音节/双音节词根
        Map<String, GeneratedWord> rootWords = new LinkedHashMap<>();
        Set<String> usedRoots = new HashSet<>();
        int rootIndex = 0;
        for (Morpheme m : modifierPool) {
            rootWords.putIfAbsent(m.key(), mintRoot(phonology, cultureSeed, rootIndex++, usedRoots, rand));
        }
        for (List<Morpheme> heads : HEADS_BY_CATEGORY.values()) {
            for (Morpheme h : heads) {
                rootWords.putIfAbsent(h.key(), mintRoot(phonology, cultureSeed, rootIndex++, usedRoots, rand));
            }
        }

        // 再按类别组合成该文化专属的术语清单
        Map<String, GeneratedTerm> generated = new LinkedHashMap<>();
        for (Category category : Category.values()) {
            List<Morpheme> heads = HEADS_BY_CATEGORY.get(category);
            Set<String> usedPairs = new HashSet<>();
            int attempts = 0;

            while (usedPairs.size() < perCategory && attempts < 32) {
                attempts++;
                Morpheme mod = modifierPool.get(rand.nextInt(modifierPool.size()));
                Morpheme head = heads.get(rand.nextInt(heads.size()));
                String pairId = mod.key() + "_" + head.key();
                if (!usedPairs.add(pairId)) {
                    continue;
                }

                GeneratedWord compound = fuse(rootWords.get(mod.key()), rootWords.get(head.key()));
                String termKey = category.name().toLowerCase(Locale.ROOT) + "_" + pairId;
                generated.put(termKey, new GeneratedTerm(
                        termKey,
                        category,
                        mod.key(),
                        head.key(),
                        compound,
                        mod.zhGloss() + head.zhGloss(),
                        mod.enGloss() + " " + head.enGloss()
                ));
            }
        }
        return Map.copyOf(generated);
    }

    private static GeneratedWord fuse(GeneratedWord modWord, GeneratedWord headWord) {
        String modIpa = stripSlashes(modWord.ipa());
        String headIpa = stripSlashes(headWord.ipa());
        String latin = modWord.latin() + headWord.latin().toLowerCase(Locale.ROOT);
        return new GeneratedWord("/" + modIpa + "." + headIpa + "/", latin);
    }

    private static GeneratedWord mintRoot(
            Phonology phonology,
            long cultureSeed,
            int index,
            Set<String> used,
            SplittableRandom rand
    ) {
        for (int attempt = 0; attempt < 64; attempt++) {
            int syllables = (attempt < 24) ? 1 : 2;
            long seed = SeedUtils.derive(cultureSeed ^ 0xA24BAED4963EE407L, index, attempt);
            GeneratedWord candidate = PhonologyGenerator.generateWord(phonology, seed, syllables);
            if (used.add(candidate.latin().toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint root word for index " + index);
    }

    private static String stripSlashes(String ipa) {
        return ipa.replace("/", "");
    }
}
