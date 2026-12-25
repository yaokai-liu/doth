package loi.doth.world.data;

import java.util.List;

public record Monument(
    String id,
    String nameKey,
    List<MonumentState> eraStates
) {}