package it.cnr.ncss.llm;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Objects;
import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Locale;

/** One bounded JSON-mode compatibility retry for a failed native-schema gateway request. */
public final class LlmHttpTransport {
    private LlmHttpTransport() { }
    @FunctionalInterface public interface JsonFallback { String request() throws Exception; }
    public record Result(int status, String body, boolean jsonFallbackUsed) { }

    /** Gemini's response_schema gateway expects enum entries to be strings.
     * Keep numeric field types, but leave finite numeric membership to the Java validators.
     * Copy recursively so the caller's original schema and prompt remain unchanged.
     */
    public static Object compatibleSchema(Object schema, String model) {
        if (model == null || !model.toLowerCase(Locale.ROOT).contains("gemini")) return schema;
        return copySchema(schema);
    }
    private static Object copySchema(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object child = entry.getValue();
                if ("enum".equals(entry.getKey()) && child instanceof List<?> values
                        && values.stream().anyMatch(item -> !(item instanceof String))) continue;
                copy.put((String) entry.getKey(), copySchema(child));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object child : list) copy.add(copySchema(child));
            return copy;
        }
        return value;
    }

    public static Result send(HttpClient client, String url, String json, boolean bounded,
                              JsonFallback fallback, String secret) throws Exception {
        HttpResponse<String> response = post(client, url, json, bounded);
        if (response.statusCode() == 502 && fallback != null) {
            String first = safeError(response.body(), secret);
            System.out.println("[LLM-STRUCTURED-FALLBACK] Native-schema request returned HTTP 502. "
                    + "Retrying once with format=json; Java action validation remains enabled. Backend: " + first);
            response = post(client, url, fallback.request(), bounded);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Native-schema request returned HTTP 502: " + first
                        + "; JSON-mode compatibility retry returned HTTP " + response.statusCode() + ": "
                        + safeError(response.body(), secret));
            }
            return new Result(response.statusCode(), response.body(), true);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("LLM request returned HTTP " + response.statusCode() + ": "
                    + safeError(response.body(), secret));
        }
        return new Result(response.statusCode(), response.body(), false);
    }
    private static HttpResponse<String> post(HttpClient client, String url, String json, boolean bounded)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (bounded) request.timeout(Duration.ofSeconds(60));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    static String safeError(String body, String secret) {
        String text = Objects.requireNonNullElse(body, "(empty response body)");
        if (secret != null && !secret.isEmpty()) {
            text = text.replace(secret, "[REDACTED]")
                    .replace(java.net.URLEncoder.encode(secret, java.nio.charset.StandardCharsets.UTF_8), "[REDACTED]");
        }
        text = text.replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._~+/-]+=*", "$1[REDACTED]")
                .replaceAll("(?i)((?:token|api[_-]?key|authorization|access[_-]?token|key)[\\\"']?\\s*[:=]\\s*[\\\"']?)[^\\s\\\"'&,}<>]+", "$1[REDACTED]")
                .replaceAll("AIza[A-Za-z0-9_-]{20,}", "[REDACTED]")
                .replaceAll("[\\r\\n\\t]+", " ");
        return text.length() > 2000 ? text.substring(0, 2000) + " [truncated]" : text;
    }
}
