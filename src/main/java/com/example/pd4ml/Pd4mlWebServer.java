package com.example.pd4ml;

import com.pd4ml.Dimensions;
import com.pd4ml.PD4ML;
import com.pd4ml.PageMargins;
import com.pd4ml.PageSize;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight HTTP server for uploading HTML/CSS/JS files and rendering them
 * via PD4ML.
 */
public class Pd4mlWebServer {

    private static final Pattern SCRIPT_TAG_PATTERN = Pattern.compile("<script\\b", Pattern.CASE_INSENSITIVE);

    private static final Path WORK_ROOT = Path.of("output", "web-sessions").toAbsolutePath();
    private static final Path UI_HTML = Path.of("ui", "index.html").toAbsolutePath();

    public static void main(String[] args) throws Exception {
        int port = 8080;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isBlank()) {
            port = Integer.parseInt(envPort.trim());
        }
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            }
        }

        Files.createDirectories(WORK_ROOT);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", Pd4mlWebServer::handleIndex);
        server.createContext("/api/render", Pd4mlWebServer::handleRender);
        server.createContext("/api/files/", Pd4mlWebServer::handleSessionFile);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();

        System.out.println("PD4ML Test UI running at http://localhost:" + port);
        System.out.println("PD4ML version: " + PD4ML.getVersion());
    }

    private static void handleIndex(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method Not Allowed");
            return;
        }
        if (!Files.isRegularFile(UI_HTML)) {
            sendText(exchange, 404, "UI file not found: " + UI_HTML);
            return;
        }
        byte[] bytes = Files.readAllBytes(UI_HTML);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void handleRender(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
            return;
        }

        long startMs = System.currentTimeMillis();
        try {
            String body = readAllUtf8(exchange.getRequestBody());
            String entryFile = extractJsonString(body, "entryFile", "");
            String pageSizeName = extractJsonString(body, "pageSize", "A4").toUpperCase(Locale.ROOT);
            boolean landscape = "true".equalsIgnoreCase(extractJsonString(body, "landscape", "false"));
            int htmlWidth = parseIntOrDefault(extractJsonString(body, "width", "1024"), 1024);
            String marginsRaw = extractJsonString(body, "margins", "15,15,15,15");
            String externalCssRaw = extractJsonString(body, "externalCss", "");
            List<UploadedFile> files = extractFilesArray(body);

            if (files.isEmpty()) {
                sendJson(exchange, 400, "{\"error\":\"No files uploaded.\"}");
                return;
            }

            String sessionId = UUID.randomUUID().toString().substring(0, 8);
            Path sessionDir = WORK_ROOT.resolve(sessionId);
            Files.createDirectories(sessionDir);

            String firstHtml = null;
            for (UploadedFile uf : files) {
                String safeName = sanitizeRelativePath(uf.name);
                if (safeName.isEmpty()) {
                    continue;
                }
                Path target = sessionDir.resolve(safeName).normalize();
                if (!target.startsWith(sessionDir)) {
                    continue;
                }
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.write(target, uf.bytes);
                if (firstHtml == null && safeName.toLowerCase(Locale.ROOT).endsWith(".html")) {
                    firstHtml = safeName;
                }
            }

            if (entryFile.isEmpty()) {
                entryFile = firstHtml != null ? firstHtml : files.get(0).name;
            }

            Path entryPath = sessionDir.resolve(sanitizeRelativePath(entryFile)).normalize();
            if (!Files.isRegularFile(entryPath)) {
                sendJson(exchange, 400, "{\"error\":\"Entry HTML file not found among uploaded files.\"}");
                return;
            }

            String htmlContent = Files.readString(entryPath, StandardCharsets.UTF_8);
            boolean hasScript = SCRIPT_TAG_PATTERN.matcher(htmlContent).find();

            float[] margins = parseMargins(marginsRaw);
            PD4ML pd4ml = new PD4ML();
            PageSize pageSize = resolvePageSize(pageSizeName);
            if (landscape) {
                pageSize = pageSize.rotate();
            }
            pd4ml.setPageSize(pageSize);
            pd4ml.setPageMargins(new PageMargins(
                    margins[0], margins[1], margins[2], margins[3], Dimensions.Units.MM));
            pd4ml.setHtmlWidth(htmlWidth);

            int externalCssCount = 0;
            if (!externalCssRaw.isBlank()) {
                for (String line : externalCssRaw.split("\\r?\\n")) {
                    String ref = line.trim();
                    if (ref.isEmpty())
                        continue;
                    URL cssUrl = resolveExternalCssUrl(ref, sessionDir);
                    pd4ml.addStyle(cssUrl, true);
                    externalCssCount++;
                }
            }

            pd4ml.readHTML(entryPath.toUri().toURL());

            Path pdfPath = sessionDir.resolve("rendered.pdf");
            try (OutputStream out = new FileOutputStream(pdfPath.toFile())) {
                pd4ml.writePDF(out);
            }

            Path pagesDir = sessionDir.resolve("pages");
            Files.createDirectories(pagesDir);
            pd4ml.renderAsImages(pagesDir.toFile(), "page", "png");

            List<String> pageUrls = new ArrayList<>();
            File[] pngFiles = pagesDir.toFile().listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".png"));
            if (pngFiles != null) {
                java.util.Arrays.sort(pngFiles, java.util.Comparator.comparing(File::getName));
                for (File f : pngFiles) {
                    pageUrls.add("/api/files/" + sessionId + "/pages/" + f.getName());
                }
            }

            long elapsedMs = System.currentTimeMillis() - startMs;
            StringBuilder json = new StringBuilder();
            json.append("{");
            json.append("\"sessionId\":\"").append(sessionId).append("\",");
            json.append("\"pdfUrl\":\"/api/files/").append(sessionId).append("/rendered.pdf\",");
            json.append("\"entryUrl\":\"/api/files/").append(sessionId).append("/")
                    .append(escapeJson(sanitizeRelativePath(entryFile))).append("\",");
            json.append("\"pdfBytes\":").append(Files.size(pdfPath)).append(",");
            json.append("\"elapsedMs\":").append(elapsedMs).append(",");
            json.append("\"pd4mlVersion\":\"").append(escapeJson(PD4ML.getVersion())).append("\",");
            json.append("\"demoMode\":").append(pd4ml.isDemoMode()).append(",");
            json.append("\"hasScript\":").append(hasScript).append(",");
            json.append("\"externalCssCount\":").append(externalCssCount).append(",");
            json.append("\"pageImages\":[");
            for (int i = 0; i < pageUrls.size(); i++) {
                if (i > 0)
                    json.append(",");
                json.append("\"").append(escapeJson(pageUrls.get(i))).append("\"");
            }
            json.append("]}");

            sendJson(exchange, 200, json.toString());
        } catch (Exception e) {
            e.printStackTrace();
            sendJson(exchange, 500, "{\"error\":\"" + escapeJson(String.valueOf(e.getMessage())) + "\"}");
        }
    }

    private static void handleSessionFile(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method Not Allowed");
            return;
        }
        String rel = exchange.getRequestURI().getPath().substring("/api/files/".length());
        Path target = WORK_ROOT.resolve(rel).normalize();
        if (!target.startsWith(WORK_ROOT) || !Files.isRegularFile(target)) {
            sendText(exchange, 404, "Not Found");
            return;
        }
        String contentType = guessContentType(target.getFileName().toString());
        byte[] bytes = Files.readAllBytes(target);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String guessContentType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf"))
            return "application/pdf";
        if (lower.endsWith(".png"))
            return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg"))
            return "image/jpeg";
        if (lower.endsWith(".svg"))
            return "image/svg+xml";
        if (lower.endsWith(".html") || lower.endsWith(".htm"))
            return "text/html; charset=UTF-8";
        if (lower.endsWith(".css"))
            return "text/css; charset=UTF-8";
        if (lower.endsWith(".js"))
            return "application/javascript; charset=UTF-8";
        return "application/octet-stream";
    }

    private static URL resolveExternalCssUrl(String ref, Path sessionDir) throws Exception {
        String cleaned = extractCssRef(ref);
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file:")) {
            return new URL(cleaned);
        }
        Path uploaded = sessionDir.resolve(sanitizeRelativePath(cleaned)).normalize();
        if (uploaded.startsWith(sessionDir) && Files.isRegularFile(uploaded)) {
            return uploaded.toUri().toURL();
        }
        Path local = Path.of(cleaned).toAbsolutePath().normalize();
        if (Files.isRegularFile(local)) {
            return local.toUri().toURL();
        }
        throw new IllegalArgumentException("External CSS not found: " + cleaned);
    }

    private static String extractCssRef(String raw) {
        String trimmed = raw.trim();
        Matcher hrefMatcher = Pattern.compile("href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
                .matcher(trimmed);
        if (hrefMatcher.find()) {
            return hrefMatcher.group(1).trim();
        }
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static PageSize resolvePageSize(String name) {
        try {
            PageSize ps = PageSize.getInstance(name);
            if (ps != null)
                return ps;
        } catch (Exception ignored) {
        }
        try {
            Object fieldVal = PageSize.class.getField(name).get(null);
            if (fieldVal instanceof PageSize)
                return (PageSize) fieldVal;
        } catch (Exception ignored) {
        }
        return PageSize.A4;
    }

    private static float[] parseMargins(String raw) {
        String[] parts = raw.split(",");
        if (parts.length != 4)
            return new float[] { 15f, 15f, 15f, 15f };
        float[] res = new float[4];
        for (int i = 0; i < 4; i++) {
            res[i] = Float.parseFloat(parts[i].trim());
        }
        return res;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String sanitizeRelativePath(String path) {
        String clean = path.replace('\\', '/').replaceAll("^/+", "");
        List<String> parts = new ArrayList<>();
        for (String p : clean.split("/")) {
            if (p.isEmpty() || ".".equals(p) || "..".equals(p))
                continue;
            parts.add(p);
        }
        return String.join("/", parts);
    }

    private static String readAllUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String extractJsonString(String json, String key, String def) {
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0)
            return def;
        int colon = json.indexOf(':', idx + search.length());
        if (colon < 0)
            return def;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        if (i >= json.length())
            return def;
        if (json.charAt(i) == '"') {
            StringBuilder sb = new StringBuilder();
            i++;
            while (i < json.length()) {
                char c = json.charAt(i);
                if (c == '\\' && i + 1 < json.length()) {
                    char next = json.charAt(i + 1);
                    if (next == 'n')
                        sb.append('\n');
                    else if (next == 'r')
                        sb.append('\r');
                    else if (next == 't')
                        sb.append('\t');
                    else
                        sb.append(next);
                    i += 2;
                } else if (c == '"') {
                    return sb.toString();
                } else {
                    sb.append(c);
                    i++;
                }
            }
            return def;
        }
        int end = i;
        while (end < json.length()) {
            char c = json.charAt(end);
            if (c == ',' || c == '}' || c == ']' || Character.isWhitespace(c))
                break;
            end++;
        }
        return json.substring(i, end);
    }

    private static List<UploadedFile> extractFilesArray(String json) {
        List<UploadedFile> list = new ArrayList<>();
        int filesIdx = json.indexOf("\"files\"");
        if (filesIdx < 0) {
            return list;
        }
        int arrStart = json.indexOf('[', filesIdx);
        int arrEnd = json.lastIndexOf(']');
        if (arrStart < 0 || arrEnd <= arrStart) {
            return list;
        }
        String arraySlice = json.substring(arrStart, arrEnd + 1);
        Pattern objPattern = Pattern.compile("\\{([^}]*)\\}");
        Matcher m = objPattern.matcher(arraySlice);
        while (m.find()) {
            String obj = m.group(0);
            String name = extractJsonString(obj, "name", "");
            String b64 = extractJsonString(obj, "contentBase64", "");
            if (!name.isEmpty()) {
                byte[] bytes = Base64.getDecoder().decode(b64);
                list.add(new UploadedFile(name, bytes));
            }
        }
        return list;
    }

    private static String unescapeJson(String s) {
        return s.replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\/", "/")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t");
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static void sendText(HttpExchange exchange, int code, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendJson(HttpExchange exchange, int code, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static final class UploadedFile {
        final String name;
        final byte[] bytes;

        UploadedFile(String name, byte[] bytes) {
            this.name = name;
            this.bytes = bytes;
        }
    }
}
