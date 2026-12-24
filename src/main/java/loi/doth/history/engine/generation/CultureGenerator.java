package loi.doth.history.engine.generation;

import loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle;
import loi.doth.history.engine.generation.PhonologyGenerator.Phonology;
import loi.doth.history.engine.generation.config.CultureGenConfig;
import loi.doth.history.model.data.Culture;
import loi.doth.history.model.data.Geography;

import java.util.List;
import java.util.Random;

public class CultureGenerator {
    public static Culture generateCulture(List<Geography> regions, long cultureSeed) {
        CultureGenConfig config = CultureGenConfig.loadStrict();
        return generateCulture(regions, cultureSeed, config);
    }

    public static Culture generateCulture(List<Geography> regions, long cultureSeed, CultureGenConfig config) {
        Random rand = new Random(cultureSeed);

        String sampledBiome = null;
        if (regions != null && !regions.isEmpty()) {
            Geography ref = regions.get(rand.nextInt(regions.size()));
            sampledBiome = ref.getBiomeType();
        }
        BiomeStyle style = config.resolveBiomeStyle(sampledBiome);

        Phonology phonology = PhonologyGenerator.createPhonology(cultureSeed, style);

        String countryName = PhonologyGenerator
                .generateWord(phonology, cultureSeed, config.countryNameSyllables)
                .latin();

        int rootSpan = config.maxRootSyllables - config.minRootSyllables + 1;
        int rootSyllables = config.minRootSyllables + rand.nextInt(rootSpan);
        String culturalRoot = PhonologyGenerator
                .generateWord(phonology, cultureSeed + 1, rootSyllables)
                .latin();

        String motif = config.architectureStyles.get(rand.nextInt(config.architectureStyles.size()));
        String colorHex = String.format("#%06x", rand.nextInt(0x1000000));

        return new Culture(
                countryName,
                culturalRoot,
                "Derived from " + style,
                motif,
                colorHex,
                List.copyOf(config.defaultDeities),
                "Dialect of " + culturalRoot,
                phonology
        );
    }
}
