package loi.doth.history.sim;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static loi.doth.Doth.MOD_ID;

public final class HistoryVisualizerServer {

    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private HistoryVisualizerServer() {}

    static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8765;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);

        server.createContext("/", HistoryVisualizerServer::handleIndex);
        server.createContext("/api/chunks", HistoryVisualizerServer::handleChunks);
        server.setExecutor(null);
        server.start();

        LOGGER.info("DOTH History Visualizer running at http://127.0.0.1:{}", port);
    }

    private static void handleIndex(HttpExchange exchange) throws IOException {
        File page_template = Paths.get("src", "main", "resources", "assets", "doth", "visualizer", "index.html").toFile();
        final String HTML_PAGE = Files.readString(page_template.toPath());
        byte[] body = HTML_PAGE.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
    private static void handleChunks(HttpExchange exchange) throws IOException {
        Map<String, String> p = parseQuery(exchange.getRequestURI().getRawQuery());
        long worldSeed = parseLong(p.get("seed"), 123456789L);
        int ox = (int) parseLong(p.get("ox"), -96);
        int oz = (int) parseLong(p.get("oz"), -96);
        int size = Math.clamp(parseLong(p.get("size"), 64), 32, 256);
        int step = Math.clamp(parseLong(p.get("step"), 1), 1, 8);
        int era = Math.clamp(parseLong(p.get("era"), 0), 0, 4);

        byte[] body = ChunkFieldRenderer
                .renderChunkWindowJson(worldSeed, ox, oz, size, step, era)
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, body.length);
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
