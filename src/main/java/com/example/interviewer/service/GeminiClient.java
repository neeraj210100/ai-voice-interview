package com.example.interviewer.service;

import com.example.interviewer.model.Models.Source;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class GeminiClient implements AiProviderClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    private final RestClient http;
    private final HttpClient redirects;
    private final String apiKey;
    private final String model;

    public GeminiClient(RestClient.Builder builder,
                        @Value("${gemini.api-key:}") String apiKey,
                        @Value("${gemini.model}") String model,
                        @Value("${gemini.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
        this.redirects = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override public String id() { return "gemini"; }
    @Override public String displayName() { return "Google Gemini"; }
    @Override public String apiKeyEnvironmentVariable() { return "GEMINI_API_KEY"; }
    @Override public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }

    @Override
    public String complete(String system, String user, int maxTokens) {
        return textOf(generate(system, user, maxTokens, false));
    }

    @Override
    public SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches) {
        JsonNode response = generate(system, user, maxTokens, true);
        JsonNode candidate = response.path("candidates").path(0);
        Map<String, Source> sources = new LinkedHashMap<>();
        for (JsonNode chunk : candidate.path("groundingMetadata").path("groundingChunks")) {
            JsonNode web = chunk.path("web");
            Source source = resolveSource(web.path("uri").asText(), web.path("title").asText());
            if (source != null) sources.putIfAbsent(source.url(), source);
        }
        String text = textOf(response);
        if (text.isBlank()) throw new IllegalStateException("Gemini web research returned no text");
        return new SearchResult(text, new ArrayList<>(sources.values()));
    }

    /**
     * Gemini Search grounding returns opaque redirect URLs on vertexaisearch.cloud.google.com rather than
     * the original page URL the model cites in its answer. Follow the redirect so the source URL is the real
     * page URL and can be matched against (and shown to the user as) the cited source.
     */
    private Source resolveSource(String url, String title) {
        if (url == null || !url.startsWith("http")) return null;
        String finalUrl = isGroundingRedirect(url) ? resolveRedirect(url) : url;
        return new Source(title == null || title.isBlank() ? finalUrl : title, finalUrl);
    }

    static boolean isGroundingRedirect(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            return "vertexaisearch.cloud.google.com".equals(host) || path.contains("grounding-api-redirect");
        } catch (Exception e) {
            return false;
        }
    }

    private String resolveRedirect(String url) {
        URI current;
        try {
            current = URI.create(url);
        } catch (Exception e) {
            return url;
        }
        for (int hop = 0; hop < 4; hop++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(current)
                        .timeout(Duration.ofSeconds(10))
                        .header("User-Agent", "Mozilla/5.0 (compatible; ai-interviewer)")
                        .GET()
                        .build();
                HttpResponse<Void> response = redirects.send(request, HttpResponse.BodyHandlers.discarding());
                Optional<String> location = response.headers().firstValue("Location");
                if (response.statusCode() >= 300 && response.statusCode() < 400 && location.isPresent()) {
                    current = current.resolve(location.get());
                    if (!isGroundingRedirect(current.toString())) return current.toString();
                    continue;
                }
                return current.toString();
            } catch (Exception e) {
                log.warn("Could not resolve Gemini grounding redirect: {}", e.toString());
                break;
            }
        }
        return url;
    }

    private JsonNode generate(String system, String user, int maxTokens, boolean webSearch) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", system))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", user)))));
        body.put("generationConfig", Map.of("maxOutputTokens", maxTokens));
        if (webSearch) body.put("tools", List.of(Map.of("google_search", Map.of())));

        return http.post().uri("/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }

    private static String textOf(JsonNode response) {
        JsonNode candidate = response.path("candidates").path(0);
        if (!candidate.isObject()) throw new IllegalStateException("Gemini returned no candidate response");
        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            // Gemini 3+ can return "thought" summary parts; those are not part of the answer.
            if (part.path("thought").asBoolean(false)) continue;
            if (part.hasNonNull("text")) text.append(part.path("text").asText());
        }
        return text.toString();
    }
}