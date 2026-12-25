package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;

public class TerrainConfig {
    public static final String FILE_NAME = "terrain.cfg.json";
    public static final ConfigSpec<TerrainConfig> SPEC =
            ConfigManager.register(FILE_NAME, TerrainConfig.class, TerrainConfig::validate);

    public Integer schemaVersion = 1;
    public Integer creationTicks = 1500;          // 1000~2000 轮，每轮 10 万年
    public Double plateScale = 1.0;               // 1.0 = 标准大陆级板块尺度
    public Double plateJitter = 0.72;             // 晶胞内种子偏移比例 [0, 0.9]
    public Double plateDriftScale = 1.0;          // 1.0 = 标准创世总漂移倍率
    public Double oceanicBaseElev = -0.45;
    public Double continentalBaseElev = 0.14;
    public Double continentalRatio = 0.38;
    public Double convergenceUplift = 0.85;
    public Double divergenceRift = 0.32;
    public Double transformShearRidge = 0.16;
    public Double boundaryWidthScale = 1.0;       // 1.0 = 标准造山边界带宽度倍率
    public Double erosionRatePerTick = 0.00045;
    public Double seaLevelElev = 0.0;

    public Double boundaryWarpScale = 1.0;        // 边界扭曲波长倍率
    public Double boundaryWarpStrength = 1.0;     // 边界扭曲振幅倍率
    public Double boundaryWarpDetailFreq = 2.7;
    public Double boundaryWarpDetailRatio = 0.32;
    public Double coastBlendScale = 1.0;          // 陆/洋平滑过渡宽度倍率
    public Double reliefScale = 1.0;              // 次级地貌起伏波长倍率
    public Double reliefDetailFreq = 2.8;         // 相对于主起伏频率的倍频
    public Double continentalReliefAmp = 0.055;
    public Double continentalBandReliefAmp = 0.14;
    public Double oceanicReliefAmp = 0.035;
    public Double oceanicBandReliefAmp = 0.06;

    public static TerrainConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    private static void validate(TerrainConfig cfg, Path path, String url) {
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", url
        );
        ConfigManager.require(
                cfg.creationTicks != null && cfg.creationTicks >= 1000 && cfg.creationTicks <= 2000,
                FILE_NAME, path, "creationTicks must be in [1000, 2000].", url
        );
        ConfigManager.require(
                isPositive(cfg.plateScale)
                        && isUnit(cfg.plateJitter) && cfg.plateJitter <= 0.9
                        && isNonNegative(cfg.plateDriftScale)
                        && isUnit(cfg.continentalRatio)
                        && isPositive(cfg.boundaryWidthScale)
                        && isNonNegative(cfg.convergenceUplift)
                        && isNonNegative(cfg.divergenceRift)
                        && isNonNegative(cfg.transformShearRidge)
                        && isNonNegative(cfg.erosionRatePerTick),
                FILE_NAME, path, "Invalid tectonic plate parameters.", url
        );
        ConfigManager.require(
                isPositive(cfg.boundaryWarpScale)
                        && isNonNegative(cfg.boundaryWarpStrength)
                        && isPositive(cfg.boundaryWarpDetailFreq)
                        && isUnit(cfg.boundaryWarpDetailRatio)
                        && isPositive(cfg.coastBlendScale)
                        && isPositive(cfg.reliefScale)
                        && isPositive(cfg.reliefDetailFreq)
                        && isNonNegative(cfg.continentalReliefAmp)
                        && isNonNegative(cfg.continentalBandReliefAmp)
                        && isNonNegative(cfg.oceanicReliefAmp)
                        && isNonNegative(cfg.oceanicBandReliefAmp),
                FILE_NAME, path, "Invalid warp or relief parameters.", url
        );
    }

    private static boolean isUnit(Double v) {
        return v != null && Double.isFinite(v) && v >= 0.0 && v <= 1.0;
    }

    private static boolean isPositive(Double v) {
        return v != null && Double.isFinite(v) && v > 0.0;
    }

    private static boolean isNonNegative(Double v) {
        return v != null && Double.isFinite(v) && v >= 0.0;
    }
}
