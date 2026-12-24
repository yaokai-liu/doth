package loi.doth.world.data;

import java.util.List;
import loi.doth.world.data.Phonology.CulturePhonology;

public record Culture(
    String name,
    String culturalRoot,
    String livelihood,
    String architecturalMotif,
    String colorPalette,
    List<String> sacredDeities,
    String primaryDialect,
    CulturePhonology phonology
) {}