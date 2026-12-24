package loi.doth.world.model.data;

import java.util.List;
import loi.doth.world.engine.generation.PhonologyGenerator;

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