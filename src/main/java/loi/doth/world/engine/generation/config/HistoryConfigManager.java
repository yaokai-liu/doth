package loi.doth.world.engine.generation.config;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class HistoryConfigManager {
    private static final Gson GSON = new Gson();
    private static final Map<String, ConfigSpec<?>> SPECS = new LinkedHashMap<>();

    private static volatile Path configDirPath;
    private static volatile String sourceRepoConfigDirUrl;

    private HistoryConfigManager() {
    }

    @SafeVarargs
    public static void registerAll(ConfigSpec<?>... specs) {
        for (ConfigSpec<?> spec : specs) {
            Objects.requireNonNull(spec, "spec must not be null.");
            SPECS.putIfAbsent(spec.fileName(), spec);
        }
    }

    @FunctionalInterface
    public interface Validator<T> {
        void validate(T config, Path path, String downloadUrl);
    }

    public record ConfigSpec<T>(
            String fileName,
            Class<T> type,
            Validator<T> validator
    ) {
    }

    public record ValidationResult(
            boolean valid,
            String fileName,
            String headline,
            Path configPath,
            String detail,
            String downloadUrl
    ) {
        public String toPlainMessage() {
            return headline + "\n"
                    + "File: " + configPath + " not exists.\n"
                    + "Reason: " + detail + "\n"
                    + "Download: " + downloadUrl;
        }
    }

    public static class HistoryConfigException extends RuntimeException {
        public HistoryConfigException(String message) {
            super(message);
        }

        public HistoryConfigException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static synchronized <T> ConfigSpec<T> register(
            String fileName,
            Class<T> type,
            Validator<T> validator
    ) {
        ConfigSpec<T> spec = new ConfigSpec<>(
                Objects.requireNonNull(fileName, "fileName must not be null"),
                Objects.requireNonNull(type, "type must not be null"),
                Objects.requireNonNull(validator, "validator must not be null")
        );
        SPECS.put(fileName, spec);
        return spec;
    }

    public static void configure(Path configDir, String repositoryUrl) {
        configDirPath = Objects.requireNonNull(configDir, "configDir must not be null");
        if (repositoryUrl == null || repositoryUrl.isBlank()) {
            throw new HistoryConfigException("repositoryUrl must not be blank");
        }
        String trimmed = repositoryUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        sourceRepoConfigDirUrl = trimmed;
    }

    public static Path resolvePath(String fileName) {
        Path baseDir = configDirPath;
        if (baseDir == null) {
            throw new HistoryConfigException(
                    "Config directory not initialized. Call HistoryConfigManager.configure(...) during mod startup."
            );
        }
        return baseDir.resolve(fileName).toAbsolutePath().normalize();
    }

    public static String getDownloadUrl(String fileName) {
        String repo = sourceRepoConfigDirUrl;
        if (repo == null) {
            throw new HistoryConfigException(
                    "Repository URL not initialized. Call HistoryConfigManager.configure(...) during mod startup."
            );
        }
        return repo + "/blob/LIU/config/" + fileName;
    }

    public static <T> T loadStrict(ConfigSpec<T> spec) {
        Path path = resolvePath(spec.fileName());
        String downloadUrl = getDownloadUrl(spec.fileName());

        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw new HistoryConfigException(formatError(
                    "Missing configuration file (" + spec.fileName() + ")",
                    path,
                    "File does not exist or is not a regular file.",
                    downloadUrl
            ));
        }

        T loaded;
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            loaded = GSON.fromJson(reader, spec.type());
        } catch (IOException | JsonParseException e) {
            throw new HistoryConfigException(formatError(
                    "Corrupted configuration file (" + spec.fileName() + ")",
                    path,
                    e.getMessage(),
                    downloadUrl
            ), e);
        }

        if (loaded == null) {
            throw new HistoryConfigException(formatError(
                    "Corrupted configuration file (" + spec.fileName() + ")",
                    path,
                    "JSON root is empty or null.",
                    downloadUrl
            ));
        }

        spec.validator().validate(loaded, path, downloadUrl);
        return loaded;
    }

    public static ValidationResult validate(ConfigSpec<?> spec) {
        Path path = resolvePath(spec.fileName());
        String downloadUrl = getDownloadUrl(spec.fileName());
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            return new ValidationResult(
                    false,
                    spec.fileName(),
                    "Missing configuration file (" + spec.fileName() + ")",
                    path,
                    "File does not exist or is not a regular file.",
                    downloadUrl
            );
        }
        try {
            loadStrict(spec);
            return new ValidationResult(true, spec.fileName(), "", path, "", downloadUrl);
        } catch (HistoryConfigException e) {
            return new ValidationResult(
                    false,
                    spec.fileName(),
                    "Corrupted configuration file (" + spec.fileName() + ")",
                    path,
                    e.getMessage(),
                    downloadUrl
            );
        }
    }

    public static List<ValidationResult> validateAllFailures() {
        List<ValidationResult> failures = new ArrayList<>();
        for (ConfigSpec<?> spec : SPECS.values()) {
            ValidationResult result = validate(spec);
            if (!result.valid()) {
                failures.add(result);
            }
        }
        return failures;
    }

    public static void require(boolean condition, String fileName, Path path, String detail, String downloadUrl) {
        if (!condition) {
            throw new HistoryConfigException(formatError(
                    "Invalid configuration value (" + fileName + ")",
                    path,
                    detail,
                    downloadUrl
            ));
        }
    }

    public static boolean hasBlank(List<String> values) {
        for (String value : values) {
            if (value == null || value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static String formatError(String headline, Path path, String detail, String downloadUrl) {
        return headline + ": " + path
                + " (" + detail + "). "
                + "Auto-generation is disabled. Please download a valid file from: "
                + downloadUrl;
    }
}
