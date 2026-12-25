package loi.doth.world.data;

public record MonumentState(
    int era,
    String ownerPolityId,
    String description,
    String monumentType,
    String difficulty
) {}