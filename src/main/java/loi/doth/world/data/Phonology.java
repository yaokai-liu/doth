package loi.doth.world.data;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class Phonology {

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

        BiomeStyle(Map<ToneTag, Double> weights) {
            this.weights = weights;
        }

        private final Map<ToneTag, Double> weights;

        public double weightFor(Set<ToneTag> tags) {
            double score = 1.0;
            for (ToneTag tag : tags) {
                score *= weights.getOrDefault(tag, 1.0);
            }
            return score;
        }
        /** 单个音素：Unicode IPA 符号、可读转写、元辅音标记与音色标签 */
        public record Phoneme(String ipa, String latin, boolean vowel, Set<ToneTag> tags) {}
    }

    /** 某个文化专属的音系 */
    public record CulturePhonology(BiomeStyle style, List<BiomeStyle.Phoneme> consonants, List<BiomeStyle.Phoneme> vowels) {}

    /** 生成结果：同时保留 IPA 读音和游戏内拼写 */
    public record GeneratedWord(String ipa, String latin) {}
}
