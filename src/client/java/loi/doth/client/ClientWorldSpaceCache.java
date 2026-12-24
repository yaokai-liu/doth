package loi.doth.client;

import loi.doth.world.model.data.WorldSpaceSnapshot;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

public final class ClientWorldSpaceCache {
    private static final AtomicReference<WorldSpaceSnapshot> CURRENT = new AtomicReference<>();

    private ClientWorldSpaceCache() {
    }

    public static void update(WorldSpaceSnapshot snapshot) {
        CURRENT.set(snapshot);
    }

    public static void clear() {
        CURRENT.set(null);
    }

    public static Optional<WorldSpaceSnapshot> get() {
        return Optional.ofNullable(CURRENT.get());
    }
}
