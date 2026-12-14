package com.example.interviewer.service;

import com.example.interviewer.model.Models.Source;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class GeminiClient implements AiProviderClient {

    private final RestClient http;
    private final String apiKey;
    private final String model;

    public GeminiClient(RestClient.Builder builder,
                        @Value("${gemini.api-key:}") String apiKey,
                        @Value("${gemini.model}") String model,
                        @Value("${gemini.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(180_000);
        this.http = builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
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
            addSource(sources, web.path("uri").asText(), web.path("title").asText());
        }
        String text = textOf(response);
        if (text.isBlank()) throw new IllegalStateException("Gemini web research returned no text");
        return new SearchResult(text, new ArrayList<>(sources.values()));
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
            if (part.hasNonNull("text")) text.append(part.path("text").asText());
        }
        return text.toString();
    }

    private static void addSource(Map<String, Source> sources, String url, String title) {
        if (url == null || !url.startsWith("http")) return;
        sources.putIfAbsent(url, new Source(title == null || title.isBlank() ? url : title, url));
    }
}