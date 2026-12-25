package loi.doth.config;

import loi.doth.config.ConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;

public class MonumentGenConfig {
    public static final String FILE_NAME = "monument.gen.cfg.json";
    public static final ConfigSpec<MonumentGenConfig> SPEC =
            ConfigManager.register(FILE_NAME, MonumentGenConfig.class, MonumentGenConfig::validate);

    public Integer schemaVersion;
    public Integer eras;
    public Integer minMonuments;
    public Integer maxMonuments;
    public Integer ancientEraCutoff;
    public Double ancientOwnerChance;
    public List<String> monumentTypes;
    public List<String> difficulties;

    public static MonumentGenConfig loadStrict() {
        return ConfigManager.loadStrict(SPEC);
    }

    private static void validate(MonumentGenConfig cfg, Path path, String downloadUrl) {
        ConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        ConfigManager.require(
                cfg.eras != null && cfg.eras > 0,
                FILE_NAME, path, "eras must be > 0.", downloadUrl
        );
        ConfigManager.require(
                cfg.minMonuments != null && cfg.maxMonuments != null
                        && cfg.minMonuments >= 0 && cfg.maxMonuments >= cfg.minMonuments,
                FILE_NAME, path, "Require 0 <= minMonuments <= maxMonuments.", downloadUrl
        );
        ConfigManager.require(
                cfg.ancientEraCutoff != null && cfg.ancientEraCutoff >= 0,
                FILE_NAME, path, "ancientEraCutoff must be >= 0.", downloadUrl
        );
        ConfigManager.require(
                cfg.ancientOwnerChance != null
                        && Double.isFinite(cfg.ancientOwnerChance)
                        && cfg.ancientOwnerChance >= 0.0
                        && cfg.ancientOwnerChance <= 1.0,
                FILE_NAME, path, "ancientOwnerChance must be in [0, 1].", downloadUrl
        );
        ConfigManager.require(
                cfg.monumentTypes != null && !cfg.monumentTypes.isEmpty()
                        && !ConfigManager.hasBlank(cfg.monumentTypes),
                FILE_NAME, path, "monumentTypes must be a non-empty list of strings.", downloadUrl
        );
        ConfigManager.require(
                cfg.difficulties != null && !cfg.difficulties.isEmpty()
                        && !ConfigManager.hasBlank(cfg.difficulties),
                FILE_NAME, path, "difficulties must be a non-empty list of strings.", downloadUrl
        );
    }
}
