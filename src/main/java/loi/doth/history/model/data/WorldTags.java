package loi.doth.history.model.data;

import loi.doth.history.engine.generation.PhonologyGenerator.BiomeStyle;

import java.util.List;
import java.util.Locale;

public final class WorldTags {
    public static final List<String> ARCH_MOTIFS = List.of(
            "Stepped Platforms", "Archways", "Sun-Spires", "Ice-Vaults",
            "Sand-Dunes", "Sunken Wells", "Floating Towers"
    );

    public static final List<String> LIVELIHOODS = List.of(
            "Agrarian", "Nomadic", "Ice-Harvesters", "Maritime",
            "Desert-Trade", "Deep-Miners", "Cloud-Walkers"
    );

    public static final List<String> RESOURCE_TAGS = List.of(
            "Iron", "Coal", "Copper", "Gold", "Timber",
            "Stone", "Water", "Salt", "Sulfur", "Mana-Crystals"
    );

    public static final List<String> TERRAIN_FEATURES = List.of(
            "Coastline", "River Valley", "Mountain Pass", "Basin",
            "Plateau", "Cavern System", "Hot Springs", "Dense Canopy"
    );

    private WorldTags() {}

    public static BiomeStyle toBiomeStyle(String livelihood, String motif) {
        if ("Ice-Harvesters".equals(livelihood) || "Ice-Vaults".equals(motif)) {
            return BiomeStyle.ICE_CAVE;
        }
        if ("Desert-Trade".equals(livelihood) || "Sand-Dunes".equals(motif) || "Sun-Spires".equals(motif)) {
            return BiomeStyle.DESERT;
        }
        if ("Maritime".equals(livelihood) || "Sunken Wells".equals(motif)) {
            return BiomeStyle.MARITIME;
        }
        return BiomeStyle.NEUTRAL;
    }

    public static String buildTitleKey(String livelihood, String motif) {
        return "doth.history.title." + slug(livelihood) + "_" + slug(motif);
    }

    private static String slug(String value) {
        return value.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }
}
