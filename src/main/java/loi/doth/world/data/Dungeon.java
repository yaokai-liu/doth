package loi.doth.world.data;

import java.util.List;

public record Dungeon(
    String id,
    String nameKey,
    List<DungeonState> eraStates
) {}