package loi.doth.world.simulate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import loi.doth.config.*;
import loi.doth.world.data.*;
import loi.doth.world.data.WorldSpaceSnapshot.WorldGenerationResult;
import loi.doth.world.engine.generation.WorldGenerator;
import loi.doth.world.simulate.ChunkFieldRenderer.NamingDisplay;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static loi.doth.Doth.MOD_ID;

public final class WorldVisualizerServer {
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final Gson GSON = new GsonBuilder().create();
    private static final Map<Long, WorldGenerationResult> WORLD_CACHE = new ConcurrentHashMap<>();
    private static final String DEFAULT_REPO_URL = "https://github.com";

    private WorldVisualizerServer() {
    }

    static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8765;
        String host = args.length > 1 ? args[1] : "127.0.0.1";
        Path configDir = args.length > 2 ? Paths.get(args[2]) : Paths.get("config/doth");
        ConfigManager.configure(configDir, DEFAULT_REPO_URL);
        ConfigManager.registerAll(
                GeographyGenConfig.SPEC,
                CultureGenConfig.SPEC,
                PolityGenConfig.SPEC,
                FigureGenConfig.SPEC,
                MonumentGenConfig.SPEC,
                EvolutionConfig.SPEC,
                CivilizationConfig.SPEC
        );
        List<ConfigManager.ValidationResult> failures = ConfigManager.validateAllFailures();
        if (!failures.isEmpty()) {
            for (ConfigManager.ValidationResult failure : failures) {
                LOGGER.error("Invalid history config:\n{}", failure.toPlainMessage());
            }
            System.exit(1);
        }

        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", WorldVisualizerServer::handleIndex);
        server.createContext("/api/chunks", WorldVisualizerServer::handleChunks);
        server.createContext("/api/world", WorldVisualizerServer::handleWorld);
        server.createContext("/visualizer.js", WorldVisualizerServer::handleScript);
        int workers = Math.max(2, Runtime.getRuntime().availableProcessors());
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(workers));
        server.start();

        LOGGER.info("DOTH History Visualizer running at http://{}:{}", host, port);
    }

    private static void handleIndex(HttpExchange exchange) throws IOException {
        Path pageTemplate = Paths.get("src", "main", "resources", "assets", "doth", "visualizer", "index.html");
        byte[] body = Files.readString(pageTemplate, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
        sendJsonOrHtml(exchange, 200, "text/html; charset=utf-8", body);
    }

    private static void handleScript(HttpExchange exchange) throws IOException {
        Path scriptPath = Paths.get("src", "main", "resources", "assets", "doth", "visualizer", "visualizer.js");
        byte[] body = Files.readString(scriptPath, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
        sendJsonOrHtml(exchange, 200, "application/javascript; charset=utf-8", body);
    }

    private static void handleChunks(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        int ox = (int) parseLong(p.get("ox"), -96);
        int oz = (int) parseLong(p.get("oz"), -96);
        int size = Math.clamp(parseLong(p.get("size"), 64), 32, 256);
        int step = Math.clamp(parseLong(p.get("step"), 1), 1, 8);
        int maxEra = Math.max(0, PolityGenConfig.loadStrict().eras - 1);
        int era = Math.clamp(parseLong(p.get("era"), 0), 0, maxEra);
        boolean refresh = "1".equals(p.get("refresh")) || "true".equalsIgnoreCase(p.get("refresh"));

        try {
            if (refresh) {
                WORLD_CACHE.remove(worldSeed);
                WorldGenerator.clearWindowCache();
            }
            byte[] body = ChunkFieldRenderer
                    .renderChunkWindowJson(worldSeed, ox, oz, size, step, era)
                    .getBytes(StandardCharsets.UTF_8);
            sendJsonOrHtml(exchange, 200, "application/json; charset=utf-8", body);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to render chunks for seed={} era={}", worldSeed, era, e);
            String errorJson = GSON.toJson(Map.of(
                    "error", e.getClass().getSimpleName(),
                    "message", e.getMessage() == null ? "" : e.getMessage()
            ));
            sendJsonOrHtml(exchange, 500, "application/json; charset=utf-8", errorJson.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void handleWorld(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        boolean refresh = "1".equals(p.get("refresh")) || "true".equalsIgnoreCase(p.get("refresh"));

        try {
            if (refresh) {
                WORLD_CACHE.remove(worldSeed);
            }
            WorldGenerationResult result = WORLD_CACHE.computeIfAbsent(
                    worldSeed,
                    WorldGenerator::generateWorldHistoryWithSpace
            );
            String json = GSON.toJson(toPayload(result));
            sendJsonOrHtml(exchange, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            String errorJson = GSON.toJson(Map.of(
                    "error", e.getClass().getSimpleName(),
                    "message", e.getMessage() == null ? "" : e.getMessage()
            ));
            sendJsonOrHtml(exchange, 500, "application/json; charset=utf-8", errorJson.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static WorldApiPayload toPayload(WorldGenerationResult result) {
        HistoryArchive archive = result.archive();
        List<CultureSummary> cultures = archive.getCultures().stream()
                .map(c -> {
                    NamingDisplay display = ChunkFieldRenderer.resolveCultureDisplay(c);
                    return new CultureSummary(
                            display.name(),
                            display.ipa(),
                            c.culturalRoot(),
                            c.architecturalMotif(),
                            display.color()
                    );
                })
                .toList();

        return new WorldApiPayload(
                archive.getWorldSeed(),
                archive.getSubSeeds(),
                archive.getRegions(),
                cultures,
                archive.getPolities(),
                archive.getFigures(),
                archive.getMonuments(),
                result.spaceSnapshot()
        );
    }

    private record CultureSummary(
            String name,
            String ipa,
            String culturalRoot,
            String architectureStyle,
            String colorHex
    ) {
    }

    private record WorldApiPayload(
            long worldSeed,
            Map<String, Long> subSeeds,
            List<Geography> regions,
            List<CultureSummary> cultures,
            List<Polity> polities,
            List<Figure> figures,
            List<Monument> monuments,
            WorldSpaceSnapshot space
    ) {
    }

    private static void sendJsonOrHtml(
            HttpExchange exchange,
            int status,
            String contentType,
            byte[] body
    ) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return map;
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
