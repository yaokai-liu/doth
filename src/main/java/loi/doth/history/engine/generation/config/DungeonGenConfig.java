package loi.doth.history.engine.generation.config;

import loi.doth.history.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;

public class DungeonGenConfig {
    public static final String FILE_NAME = "dungeongen.cfg.json";
    public static final ConfigSpec<DungeonGenConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, DungeonGenConfig.class, DungeonGenConfig::validate);

    public Integer schemaVersion;
    public Integer eras;
    public Integer minDungeons;
    public Integer maxDungeons;
    public Integer ancientEraCutoff;
    public Double ancientOwnerChance;
    public List<String> dungeonTypes;
    public List<String> difficulties;

    public static DungeonGenConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    private static void validate(DungeonGenConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.eras != null && cfg.eras > 0,
                FILE_NAME, path, "eras must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minDungeons != null && cfg.maxDungeons != null
                        && cfg.minDungeons >= 0 && cfg.maxDungeons >= cfg.minDungeons,
                FILE_NAME, path, "Require 0 <= minDungeons <= maxDungeons.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.ancientEraCutoff != null && cfg.ancientEraCutoff >= 0,
                FILE_NAME, path, "ancientEraCutoff must be >= 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.ancientOwnerChance != null
                        && Double.isFinite(cfg.ancientOwnerChance)
                        && cfg.ancientOwnerChance >= 0.0
                        && cfg.ancientOwnerChance <= 1.0,
                FILE_NAME, path, "ancientOwnerChance must be in [0, 1].", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.dungeonTypes != null && !cfg.dungeonTypes.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.dungeonTypes),
                FILE_NAME, path, "dungeonTypes must be a non-empty list of strings.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.difficulties != null && !cfg.difficulties.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.difficulties),
                FILE_NAME, path, "difficulties must be a non-empty list of strings.", downloadUrl
        );
    }
}
