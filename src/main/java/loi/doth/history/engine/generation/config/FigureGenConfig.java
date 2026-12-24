package loi.doth.history.engine.generation.config;

import loi.doth.history.engine.generation.config.HistoryConfigManager.ConfigSpec;

import java.nio.file.Path;
import java.util.List;

public class FigureGenConfig {
    public static final String FILE_NAME = "figuregen.cfg.json";
    public static final ConfigSpec<FigureGenConfig> SPEC =
            HistoryConfigManager.register(FILE_NAME, FigureGenConfig.class, FigureGenConfig::validate);

    public Integer schemaVersion;
    public Integer minFigures;
    public Integer maxFigures;
    public Integer nameSyllables;
    public Integer titleSyllables;
    public Integer maxBirthEraExclusive;
    public Integer minLifespanEras;
    public Integer maxLifespanEras;
    public List<String> personalities;
    public List<String> fates;

    public static FigureGenConfig loadStrict() {
        return HistoryConfigManager.loadStrict(SPEC);
    }

    private static void validate(FigureGenConfig cfg, Path path, String downloadUrl) {
        HistoryConfigManager.require(
                cfg.schemaVersion != null && cfg.schemaVersion == 1,
                FILE_NAME, path, "Expected schemaVersion = 1.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minFigures != null && cfg.maxFigures != null
                        && cfg.minFigures >= 0 && cfg.maxFigures >= cfg.minFigures,
                FILE_NAME, path, "Require 0 <= minFigures <= maxFigures.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.nameSyllables != null && cfg.nameSyllables > 0,
                FILE_NAME, path, "nameSyllables must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.titleSyllables != null && cfg.titleSyllables > 0,
                FILE_NAME, path, "titleSyllables must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.maxBirthEraExclusive != null && cfg.maxBirthEraExclusive > 0,
                FILE_NAME, path, "maxBirthEraExclusive must be > 0.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.minLifespanEras != null && cfg.maxLifespanEras != null
                        && cfg.minLifespanEras >= 0 && cfg.maxLifespanEras >= cfg.minLifespanEras,
                FILE_NAME, path, "Require 0 <= minLifespanEras <= maxLifespanEras.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.personalities != null && !cfg.personalities.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.personalities),
                FILE_NAME, path, "personalities must be a non-empty list of strings.", downloadUrl
        );
        HistoryConfigManager.require(
                cfg.fates != null && !cfg.fates.isEmpty()
                        && !HistoryConfigManager.hasBlank(cfg.fates),
                FILE_NAME, path, "fates must be a non-empty list of strings.", downloadUrl
        );
    }
}
