package loi.doth.world.data;

public record DungeonState(
    int era,
    String ownerPolityId,
    String description,
    String dungeonType,
    String difficulty
) {}