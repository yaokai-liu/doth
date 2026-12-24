package loi.doth.history.model.data;

public record DungeonState(
    int era,
    String ownerPolityId,
    String description,
    String dungeonType,
    String difficulty
) {}