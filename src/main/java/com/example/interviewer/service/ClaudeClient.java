package com.example.interviewer.service;

import com.example.interviewer.model.Models.Source;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

/** Anthropic Messages API client (plain completions + the server-side web search tool). */
@Component
public class ClaudeClient implements AiProviderClient {

    private final RestClient http;
    private final String apiKey;
    private final String model;

    public ClaudeClient(RestClient.Builder builder,
                        @Value("${anthropic.api-key:}") String apiKey,
                        @Value("${anthropic.model}") String model,
                        @Value("${anthropic.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(10_000);
        f.setReadTimeout(180_000);               // web research can take a while
        this.http = builder.clone().baseUrl(baseUrl).requestFactory(f).build();
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override public String id() { return "anthropic"; }
    @Override public String displayName() { return "Claude"; }
    @Override public String apiKeyEnvironmentVariable() { return "ANTHROPIC_API_KEY"; }
    @Override public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }

    private JsonNode post(Map<String, Object> body) {
        return http.post().uri("/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }

    private static String textOf(JsonNode res) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode block : res.path("content")) {
            if ("text".equals(block.path("type").asText())) sb.append(block.path("text").asText());
        }
        return sb.toString();
    }

    @Override public String complete(String system, String user, int maxTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("system", system);
        body.put("messages", List.of(Map.of("role", "user", "content", user)));
        return textOf(post(body));
    }


    /**
     * Runs a request with Anthropic's server-side web search tool. The API performs the searches itself;
     * we only handle pause_turn continuation and collect every URL the search actually returned, so callers
     * can verify that any source link the model cites is real.
     */
    @Override
    public SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches) {
        List<Object> messages = new ArrayList<>();
        messages.add(Map.of("role", "user", "content", user));
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "web_search_20250305");
        tool.put("name", "web_search");
        tool.put("max_uses", maxSearches);

        StringBuilder text = new StringBuilder();
        Map<String, Source> sources = new LinkedHashMap<>();

        for (int round = 0; round < 4; round++) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("max_tokens", maxTokens);
            body.put("system", system);
            body.put("messages", messages);
            body.put("tools", List.of(tool));
            JsonNode res = post(body);
            JsonNode content = res.path("content");

            for (JsonNode b : content) {
                String type = b.path("type").asText();
                if ("text".equals(type)) {
                    text.append(b.path("text").asText());
                    for (JsonNode c : b.path("citations")) addSource(sources, c.path("url").asText(), c.path("title").asText());
                } else if ("web_search_tool_result".equals(type) && b.path("content").isArray()) {
                    for (JsonNode r : b.path("content"))
                        addSource(sources, r.path("url").asText(), r.path("title").asText());
                }
            }
            if ("pause_turn".equals(res.path("stop_reason").asText())) {
                Map<String, Object> assistant = new LinkedHashMap<>();
                assistant.put("role", "assistant");
                assistant.put("content", content);       // hand the paused turn back as-is to continue it
                messages.add(assistant);
                continue;
            }
            break;
        }
        if (text.isEmpty()) throw new IllegalStateException("Web research returned no text");
        return new AiProviderClient.SearchResult(text.toString(), new ArrayList<>(sources.values()));
    }

    private static void addSource(Map<String, Source> m, String url, String title) {
        if (url == null || !url.startsWith("http")) return;
        m.putIfAbsent(url, new Source(title == null || title.isBlank() ? url : title, url));
    }
}
