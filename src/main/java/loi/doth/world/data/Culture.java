package loi.doth.world.data;

import java.util.List;

public final class Culture {

    private Culture() {
    }

    public enum StyleGroup {
        MARITIME,
        ARID,
        BOREAL,
        HIGHLAND,
        TEMPERATE
    }

    public enum VowelHarmony {
        FRONT,
        BACK,
        NEUTRAL
    }

    public enum CultureTier {
        LOCAL_CULTURE,
        NATION_PEOPLE
    }

    public record Phoneme(
            String ipa,
            String latin,
            boolean vowel,
            boolean codaAllowed,
            boolean sonorant,
            boolean sibilant,
            boolean guttural,
            VowelHarmony harmony
    ) {
    }

    public record CulturePhonology(
            StyleGroup style,
            VowelHarmony dominantHarmony,
            List<Phoneme> onsets,
            List<Phoneme> codas,
            List<Phoneme> vowels,
            double closedSyllableChance
    ) {
    }

    public record GeneratedWord(String ipa, String latin) {
    }

    public record AccentProfile(
            double meanElev,
            double relief,
            double meanTemp,
            double meanMoisture,
            double coastShare,
            double closedSyllableBias,
            double gutturalBias,
            double sibilantBias,
            double sonorantBias
    ) {
    }

    public record CultureState(
            String cultureId,
            String displayName,
            String ipaName,
            CultureTier tier,
            int stableNationSteps,
            CulturePhonology phonology
    ) {
    }

    public record CultureArchetype(
            String cultureId,
            String displayName,
            String ipaName,
            StyleGroup styleGroup,
            Terrain.BiomeBand originBiome,
            AccentProfile accent,
            CulturePhonology phonology,
            long cultureSeed
    ) {
    }

}
