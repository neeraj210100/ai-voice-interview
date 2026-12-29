package com.example.interviewer.service;

import com.example.interviewer.model.Models.Source;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** OpenRouter client (OpenAI-compatible chat completions + its web search plugin). */
@Component
public class OpenRouterClient implements AiProviderClient {

    private static final Logger log = LoggerFactory.getLogger(OpenRouterClient.class);

    private final RestClient http;
    private final String apiKey;
    private final String model;

    public OpenRouterClient(RestClient.Builder builder,
                            @Value("${openrouter.api-key:}") String apiKey,
                            @Value("${openrouter.model}") String model,
                            @Value("${openrouter.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override public String id() { return "openrouter"; }
    @Override public String displayName() { return "OpenRouter"; }
    @Override public String apiKeyEnvironmentVariable() { return "OPENROUTER_API_KEY"; }
    @Override public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }

    @Override
    public String complete(String system, String user, int maxTokens) {
        JsonNode response = completeRequest(system, user, maxTokens, false, 0);
        JsonNode message = response.path("choices").path(0).path("message");
        String text = contentOf(message);
        if (text.isBlank()) {
            throw new IllegalStateException("OpenRouter returned no text (finish_reason="
                    + response.path("choices").path(0).path("finish_reason").asText("unknown") + ")");
        }
        return text;
    }

    @Override
    public SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches) {
        JsonNode response = completeRequest(system, user, maxTokens, true, maxSearches);
        JsonNode message = response.path("choices").path(0).path("message");
        String text = contentOf(message);
        if (text.isBlank()) {
            throw new IllegalStateException("OpenRouter web research returned no text (finish_reason="
                    + response.path("choices").path(0).path("finish_reason").asText("unknown") + ")");
        }

        Map<String, Source> sources = new LinkedHashMap<>();
        for (JsonNode annotation : message.path("annotations")) {
            JsonNode citation = annotation.path("url_citation");
            if (citation.isObject()) addSource(sources, citation.path("url").asText(), citation.path("title").asText());
        }
        collectCitations(sources, message.path("citations"));
        collectCitations(sources, response.path("citations"));
        return new SearchResult(text, new ArrayList<>(sources.values()));
    }

    /**
     * Sends the request and retries once with a larger token budget if the provider returned no content
     * (reasoning models can consume the whole max_tokens budget and leave finish_reason=length with empty content).
     */
    private JsonNode completeRequest(String system, String user, int maxTokens, boolean webSearch, int maxSearches) {
        JsonNode response = post(requestBody(system, user, maxTokens, webSearch, maxSearches));
        JsonNode error = response.path("error");
        if (error.isObject()) {
            throw new IllegalStateException("OpenRouter error: " + error.path("message").asText(error.toString()));
        }
        String text = contentOf(response.path("choices").path(0).path("message"));
        if (!text.isBlank()) return response;

        int retryTokens = Math.min(Math.max(maxTokens * 3, 2048), 32000);
        log.warn("OpenRouter returned empty content (model={}, finish_reason={}); retrying with max_tokens={}",
                model, response.path("choices").path(0).path("finish_reason").asText("unknown"), retryTokens);
        return post(requestBody(system, user, retryTokens, webSearch, maxSearches));
    }

    private Map<String, Object> requestBody(String system, String user, int maxTokens, boolean webSearch, int maxSearches) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", system));
        messages.add(Map.of("role", "user", "content", user));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        // OpenRouter counts reasoning tokens inside max_tokens; add headroom and keep reasoning low so
        // small budgets (profile extraction, acknowledgements) still leave room for actual output.
        body.put("max_tokens", maxTokens + Math.max(maxTokens / 4, 32));
        body.put("reasoning", Map.of("effort", "low"));
        body.put("messages", messages);
        if (webSearch) {
            Map<String, Object> plugin = new LinkedHashMap<>();
            plugin.put("id", "web");
            if (maxSearches > 0) plugin.put("max_results", Math.min(maxSearches, 10));
            body.put("plugins", List.of(plugin));
        }
        return body;
    }

    private JsonNode post(Map<String, Object> body) {
        return http.post().uri("/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .header("X-Title", "ai-interviewer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }

    private static String contentOf(JsonNode message) {
        JsonNode content = message.path("content");
        if (content.isTextual()) return content.asText();
        StringBuilder sb = new StringBuilder();
        if (content.isArray()) {
            for (JsonNode part : content) {
                if (part.hasNonNull("text")) sb.append(part.path("text").asText());
            }
        }
        return sb.toString();
    }

    private static void collectCitations(Map<String, Source> sources, JsonNode citations) {
        if (!citations.isArray()) return;
        for (JsonNode c : citations) {
            if (c.isTextual()) addSource(sources, c.asText(), "");
            else if (c.isObject()) addSource(sources, c.path("url").asText(), c.path("title").asText());
        }
    }

    private static void addSource(Map<String, Source> sources, String url, String title) {
        if (url == null || !url.startsWith("http")) return;
        sources.putIfAbsent(url, new Source(title == null || title.isBlank() ? url : title, url));
    }
}
