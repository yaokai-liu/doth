package loi.doth.world.engine.generation;

public final class SeedUtils {
    private static final long GEO_SALT     = 0x9E3779B97F4A7C15L;
    private static final long POLITY_SALT  = 0xBF58476D1CE4E5B9L;
    private static final long CULTURE_SALT = 0x94D049BB133111EBL;
    private static final long FIGURE_SALT  = 0xD6E8FEB86659FD93L;
    private static final long MONUMENT_SALT = 0xA0761D6478BD642FL;

    private SeedUtils() {}

    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static long derive(long seed, long salt, long index) {
        return mix64(seed ^ salt ^ mix64(index));
    }

    public static long getGeoSeed(long worldSeed)     { return mix64(worldSeed ^ GEO_SALT); }
    public static long getPolitySeed(long worldSeed)  { return mix64(worldSeed ^ POLITY_SALT); }
    public static long getCultureSeed(long worldSeed) { return mix64(worldSeed ^ CULTURE_SALT); }
    public static long getFigureSeed(long worldSeed)  { return mix64(worldSeed ^ FIGURE_SALT); }
    public static long getMonumentSeed(long worldSeed) { return mix64(worldSeed ^ MONUMENT_SALT); }
}
