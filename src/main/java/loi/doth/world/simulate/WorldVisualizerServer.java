package loi.doth.world.simulate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import loi.doth.config.ConfigManager;
import loi.doth.config.ResourceConfig;
import loi.doth.config.SettlementConfig;
import loi.doth.config.TerrainConfig;
import loi.doth.world.data.Civilization.InitialSettlementRecord;
import loi.doth.world.data.Civilization.PolityState;
import loi.doth.world.data.Civilization.SettlementSnapshot;
import loi.doth.world.data.Culture.CultureArchetype;
import loi.doth.world.data.Culture.CultureState;
import loi.doth.world.data.Evolution.ChronicleEntry;
import loi.doth.world.data.Evolution.EvolutionResult;
import loi.doth.world.data.Terrain.GeoAnomaly;
import loi.doth.world.data.World.GeneratedWorld;
import loi.doth.world.engine.generation.SettlementEvolutionEngine;
import loi.doth.world.engine.generation.WorldGenerator;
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
import java.util.concurrent.Executors;

import static loi.doth.Doth.MOD_ID;

public final class WorldVisualizerServer {
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final Gson GSON = new GsonBuilder().create();
    private static final Map<String, GeneratedWorld> WORLD_CACHE = new ConcurrentHashMap<>();
    private static final String DEFAULT_REPO_URL = "https://github.com";

    private record WorldSummaryPayload(
            long worldSeed,
            long geoSeed,
            int creationTicks,
            double creationYears,
            int civilizationSteps,
            int civilizationYears,
            String debugSummary,
            List<CultureSummary> cultures,
            List<PolityState> polities,
            List<SettlementSnapshot> settlements,
            List<GeoAnomaly> anomalies,
            List<ChronicleEntry> chronicles
    ) {
    }

    private record CultureSummary(
            String cultureId,
            String name,
            String ipa,
            String styleGroup,
            String tier,
            int stableNationSteps
    ) {
    }

    private WorldVisualizerServer() {
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9000;
        String host = args.length > 1 ? args[1] : "127.0.0.1";
        Path configDir = args.length > 2 ? Paths.get(args[2]) : Paths.get("config/doth");
        ConfigManager.configure(configDir, DEFAULT_REPO_URL);
        ConfigManager.registerAll(
                TerrainConfig.SPEC,
                ResourceConfig.SPEC,
                SettlementConfig.SPEC
        );
        List<ConfigManager.ValidationResult> failures = ConfigManager.validateAllFailures();
        if (!failures.isEmpty()) {
            for (ConfigManager.ValidationResult failure : failures) {
                LOGGER.error("Invalid config:\n{}", failure.toPlainMessage());
            }
            System.exit(1);
        }

        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", WorldVisualizerServer::handleIndex);
        server.createContext("/api/chunks", WorldVisualizerServer::handleChunks);
        server.createContext("/api/world", WorldVisualizerServer::handleWorld);
        server.createContext("/api/meta", WorldVisualizerServer::handleMeta);
        server.createContext("/api/spawn", WorldVisualizerServer::handleSpawn);
        server.createContext("/visualizer.js", WorldVisualizerServer::handleScript);

        int workers = Math.max(2, Runtime.getRuntime().availableProcessors());
        server.setExecutor(Executors.newFixedThreadPool(workers));
        server.start();

        LOGGER.info("DOTH History Visualizer running at http://{}:{}", host, port);
    }

    private static void handleIndex(HttpExchange exchange) throws IOException {
        Path pageTemplate = Paths.get("src", "main", "resources", "assets", "doth", "visualizer", "index.html");
        byte[] body = Files.readString(pageTemplate, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
        sendResponse(exchange, 200, "text/html; charset=utf-8", body);
    }

    private static void handleScript(HttpExchange exchange) throws IOException {
        Path scriptPath = Paths.get("src", "main", "resources", "assets", "doth", "visualizer", "visualizer.js");
        byte[] body = Files.readString(scriptPath, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
        sendResponse(exchange, 200, "application/javascript; charset=utf-8", body);
    }

    private static void handleMeta(HttpExchange exchange) throws IOException {
        byte[] body = WorldWindowRenderer.renderBiomesMetaJson().getBytes(StandardCharsets.UTF_8);
        sendResponse(exchange, 200, "application/json; charset=utf-8", body);
    }

    private static void handleSpawn(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        try {
            int[] spawn = WorldGenerator.findSpawnChunk(worldSeed);
            String json = GSON.toJson(Map.of("cx", spawn[0], "cz", spawn[1]));
            sendResponse(exchange, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            LOGGER.error("Failed to locate spawn chunk for seed={}", worldSeed, e);
            sendError(exchange, e);
        }
    }

    private static void handleChunks(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        int ox = (int) parseLong(p.get("ox"), -96);
        int oz = (int) parseLong(p.get("oz"), -96);
        int size = (int) Math.clamp(parseLong(p.get("size"), 64), 32, 256);
        int step = (int) Math.clamp(parseLong(p.get("step"), 1), 1, 64);
        int maxStep = Math.max(0, SettlementEvolutionEngine.TOTAL_STEPS - 1);
        int era = (int) Math.clamp(parseLong(p.get("era"), 0), 0, maxStep);
        boolean refresh = "1".equals(p.get("refresh")) || "true".equalsIgnoreCase(p.get("refresh"));

        try {
            if (refresh) {
                WORLD_CACHE.clear();
                WorldWindowRenderer.clearCache();
                WorldGenerator.reloadAll();
            }
            boolean includeMeta = !"0".equals(p.get("meta"))
                    && !"false".equalsIgnoreCase(p.get("meta"));
            boolean enableCivilization = !"0".equals(p.get("civ"))
                    && !"false".equalsIgnoreCase(p.get("civ"));
            byte[] body = WorldWindowRenderer
                    .renderChunkWindowJson(worldSeed, ox, oz, size, step, era, includeMeta, enableCivilization)
                    .getBytes(StandardCharsets.UTF_8);
            sendResponse(exchange, 200, "application/json; charset=utf-8", body);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to render chunks for seed={} step={}", worldSeed, era, e);
            sendError(exchange, e);
        }
    }

    private static void handleWorld(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        int ox = (int) parseLong(p.get("ox"), -256);
        int oz = (int) parseLong(p.get("oz"), -256);
        int span = (int) Math.clamp(parseLong(p.get("span"), 512), 64, 4096);
        int maxX = ox + span;
        int maxZ = oz + span;
        boolean refresh = "1".equals(p.get("refresh")) || "true".equalsIgnoreCase(p.get("refresh"));

        try {
            if (refresh) {
                WORLD_CACHE.clear();
                WorldWindowRenderer.clearCache();
                WorldGenerator.reloadAll();
            }
            String key = worldSeed + ":" + ox + ":" + oz + ":" + maxX + ":" + maxZ;
            GeneratedWorld world = WORLD_CACHE.computeIfAbsent(
                    key,
                    k -> WorldGenerator.generateForChunkBox(worldSeed, ox, oz, maxX, maxZ)
            );
            String json = GSON.toJson(toPayload(world));
            sendResponse(exchange, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            LOGGER.error("Failed to generate world summary for seed={}", worldSeed, e);
            sendError(exchange, e);
        }
    }

    private static WorldSummaryPayload toPayload(GeneratedWorld world) {
        EvolutionResult evo = world.evolution();
        Map<String, CultureArchetype> archetypes = world.initialCultures();
        List<CultureSummary> cultures = evo.cultures().values().stream()
                .map(cs -> {
                    CultureArchetype arch = archetypes.get(cs.cultureId());
                    String style = arch != null ? arch.styleGroup().name() : "TEMPERATE";
                    return new CultureSummary(
                            cs.cultureId(),
                            cs.displayName(),
                            cs.ipaName(),
                            style,
                            cs.tier().name(),
                            cs.stableNationSteps()
                    );
                })
                .toList();

        List<InitialSettlementRecord> ignored = world.initialSettlements();
        if (ignored.isEmpty() && !cultures.isEmpty()) {
            LOGGER.debug("Generated world {} has cultures without initial settlements", world.worldSeed());
        }

        return new WorldSummaryPayload(
                world.worldSeed(),
                world.geoSeed(),
                world.creationTicks(),
                world.creationYears(),
                world.civilizationSteps(),
                world.civilizationYears(),
                world.debugSummary(),
                cultures,
                List.copyOf(evo.polities().values()),
                evo.finalSettlements(),
                evo.anomalies(),
                evo.chronicles()
        );
    }

    private static void sendError(HttpExchange exchange, RuntimeException e) throws IOException {
        String errorJson = GSON.toJson(Map.of(
                "error", e.getClass().getSimpleName(),
                "message", e.getMessage() == null ? "" : e.getMessage()
        ));
        sendResponse(exchange, 500, "application/json; charset=utf-8", errorJson.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendResponse(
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
        if (query == null || query.isEmpty()) {
            return map;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(
                        URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8)
                );
            }
        }
        return map;
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
