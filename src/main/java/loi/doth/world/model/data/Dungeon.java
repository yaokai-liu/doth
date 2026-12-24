package loi.doth.world.model.data;

import java.util.List;

public record Dungeon(
    String id,
    String nameKey,
    List<DungeonState> eraStates
) {}