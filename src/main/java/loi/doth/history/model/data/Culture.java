package loi.doth.history.model.data;

import java.util.List;
import loi.doth.history.engine.generation.PhonologyGenerator;

public record Culture(
    String name,
    String culturalRoot,
    String livelihood,
    String architecturalMotif,
    String colorPalette,
    List<String> sacredDeities,
    String primaryDialect,
    PhonologyGenerator.Phonology phonology
) {}