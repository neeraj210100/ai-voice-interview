package com.example.interviewer.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/** Minimal Anthropic Messages API client. */
@Component
public class ClaudeClient {

    private final RestClient http;
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String model;

    public ClaudeClient(RestClient.Builder builder, ObjectMapper mapper,
                        @Value("${anthropic.api-key:}") String apiKey,
                        @Value("${anthropic.model}") String model,
                        @Value("${anthropic.base-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.model = model;
    }

    public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }

    public String complete(String system, String user, int maxTokens) {
        Map<String, Object> body = Map.of(
                "model", model,
                "max_tokens", maxTokens,
                "system", system,
                "messages", List.of(Map.of("role", "user", "content", user)));
        JsonNode res = http.post().uri("/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
        StringBuilder sb = new StringBuilder();
        for (JsonNode block : res.path("content")) {
            if ("text".equals(block.path("type").asText())) sb.append(block.path("text").asText());
        }
        return sb.toString();
    }

    /** Calls the model and parses the first JSON object in the reply. */
    public JsonNode completeJson(String system, String user, int maxTokens) throws Exception {
        String text = complete(system + "\nRespond with a single valid JSON object only. No prose, no markdown fences.", user, maxTokens);
        int s = text.indexOf('{'), e = text.lastIndexOf('}');
        if (s < 0 || e <= s) throw new IllegalStateException("Model did not return JSON");
        return mapper.readTree(text.substring(s, e + 1));
    }
}
