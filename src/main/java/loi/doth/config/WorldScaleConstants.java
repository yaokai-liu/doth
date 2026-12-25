package loi.doth.config;

public final class WorldScaleConstants {
    /** 模拟与调试用一维边长尺度（全存档通用） */
    public static final int CHUNK_METERS = 16;
    public static final int AREA_CHUNKS = 64;                    // 1,024 m
    public static final int LOCAL_CHUNKS = 16 * AREA_CHUNKS;     // 1,024 chunks (16,384 m)
    public static final int REGION_CHUNKS = 16 * LOCAL_CHUNKS;   // 16,384 chunks (262,144 m)
    public static final int LANDY_CHUNKS = 16 * REGION_CHUNKS;   // 262,144 chunks (4,194,304 m)

    /** 均值基准半径（一维跨度的一半，实际生成围绕均值浮动） */
    public static final double MEAN_CITY_STATE_RADIUS_CHUNKS = LOCAL_CHUNKS * 0.5;        // 512 chunks
    public static final double MEAN_GOD_DEMON_RADIUS_CHUNKS = LOCAL_CHUNKS * 0.5;         // 512 chunks
    public static final double MIN_EPOCHAL_SPAN_CHUNKS = LANDY_CHUNKS * 0.5;              // 131,072 chunks (0.5 landy)
    public static final double MIN_EPOCHAL_RADIUS_CHUNKS = MIN_EPOCHAL_SPAN_CHUNKS * 0.5; // 65,536 chunks
    public static final double MEAN_EPOCHAL_RADIUS_CHUNKS = LANDY_CHUNKS * 0.375;         // 98,304 chunks

    /** 游戏内文本距离单位（一维边长）：1 polze = 1 chunk = 16 m；1 leir = 1,024 m = 64 polze */
    public static final int CHUNKS_PER_POLZE = 1;
    public static final int LEIR_METERS = 1024;
    public static final int POLZE_PER_LEIR = LEIR_METERS / CHUNK_METERS; // 64

    private WorldScaleConstants() {}

    /** 游戏内史料与 UI 文本：只输出 polze 或 数量级 + leir */
    public static String formatGameLength(double chunks) {
        double polze = Math.max(0.0, chunks / CHUNKS_PER_POLZE);
        if (polze < POLZE_PER_LEIR) {
            return String.format("%.0f polze", polze);
        }
        double leir = polze / POLZE_PER_LEIR;
        if (leir < 10.0) {
            return String.format("%.1f leir", leir);
        }
        return String.format("%.0f leir", leir);
    }

    /** 调试日志专用：按 landy / region / local / area / chunk 输出内部模拟尺度 */
    public static String formatDebugLength(double chunks) {
        double c = Math.max(0.0, chunks);
        if (c >= LANDY_CHUNKS * 0.5) {
            return String.format("%.2f landy (%.0f chunks)", c / LANDY_CHUNKS, c);
        }
        if (c >= REGION_CHUNKS) {
            return String.format("%.2f region (%.0f chunks)", c / REGION_CHUNKS, c);
        }
        if (c >= LOCAL_CHUNKS) {
            return String.format("%.2f local (%.0f chunks)", c / LOCAL_CHUNKS, c);
        }
        if (c >= AREA_CHUNKS) {
            return String.format("%.2f area (%.0f chunks)", c / AREA_CHUNKS, c);
        }
        return String.format("%.0f chunks", c);
    }
}
