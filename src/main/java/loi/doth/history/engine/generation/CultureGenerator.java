package loi.doth.history.engine.generation;

import loi.doth.history.model.data.Culture;
import loi.doth.history.model.data.Geography;
import java.util.List;
import java.util.Random;

public class CultureGenerator {
    private static final String[] ARCH_MOTIFS = {"Stepped Platforms", "Archways", "Sun-Spires", "Ice-Vaults", "Sand-Dunes", "Sunken Wells", "Floating Towers"};

    /**
     * 基于地理区域生成文化。
     * 文化不再依赖于国家（Polity），而是基于地理环境（BiomeStyle）和文化种子生成。
     */
    public static Culture generateCulture(List<Geography> regions, long cultureSeed) {
        Random rand = new Random(cultureSeed);
        
        // 从地理区域中采样生物群系来确定文化的音色风格
        loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle style;
        if (regions != null && !regions.isEmpty()) {
            Geography ref = regions.get(rand.nextInt(regions.size()));
            String biome = ref.getBiomeType();
            if (biome.contains("Ice") || biome.contains("Tundra")) style = loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle.ICE_CAVE;
            else if (biome.contains("Desert")) style = loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle.DESERT;
            else if (biome.contains("Ocean") || biome.contains("Swamp")) style = loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle.MARITIME;
            else style = loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle.NEUTRAL;
        } else {
            style = loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle.NEUTRAL;
        }

        // 生成文化专属音系
        loi.doth.history.engine.generation.PhonologyGenerator.Phonology phonology = 
            loi.doth.history.engine.generation.PhonologyGenerator.createPhonology(cultureSeed, style);

        // 使用文化种子生成名字（基于 Phonology 生成）
        // 国号（3音节）
        String countryName = loi.doth.history.engine.generation.PhonologyGenerator.generateWord(phonology, cultureSeed, 3).latin();
        // 文化根源（2-3音节）
        int rootSyllables = 2 + rand.nextInt(2);
        String culturalRoot = loi.doth.history.engine.generation.PhonologyGenerator.generateWord(phonology, cultureSeed + 1, rootSyllables).latin();
        
        String nameKey = "doth.history.culture." + countryName.toLowerCase().replace(" ", ".");
        
        String motif = ARCH_MOTIFS[rand.nextInt(ARCH_MOTIFS.length)];
        
        return new Culture(
            countryName,
            culturalRoot,
            "Derived from " + style.toString(),
            motif,
            "#" + Integer.toHexString(rand.nextInt(0xFFFFFF)),
            List.of("The Great Spirit", "The Void"),
            "Dialect of " + culturalRoot,
            phonology
        );
    }
}