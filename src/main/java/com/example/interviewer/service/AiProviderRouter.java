package com.example.interviewer.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

@Component
public class AiProviderRouter {

    private final AiProviderClient provider;

    public AiProviderRouter(List<AiProviderClient> providers,
                            @Value("${ai.provider:anthropic}") String providerId) {
        String selected = normalize(providerId);
        this.provider = providers.stream()
                .filter(candidate -> candidate.id().equals(selected))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unsupported AI_PROVIDER '" + providerId
                        + "'. Supported providers: anthropic, gemini, openrouter."));
    }

    private static String normalize(String providerId) {
        return switch (providerId == null ? "" : providerId.trim().toLowerCase(Locale.ROOT)) {
            case "anthropic", "claude" -> "anthropic";
            case "gemini", "google" -> "gemini";
            case "openrouter", "open-router" -> "openrouter";
            default -> providerId == null ? "" : providerId.trim().toLowerCase(Locale.ROOT);
        };
    }

    public boolean enabled() { return provider.enabled(); }
    public String displayName() { return provider.displayName(); }
    public String apiKeyEnvironmentVariable() { return provider.apiKeyEnvironmentVariable(); }
    public String complete(String system, String user, int maxTokens) { return provider.complete(system, user, maxTokens); }
    public JsonNode completeJson(String system, String user, int maxTokens) throws Exception {
        return provider.completeJson(system, user, maxTokens);
    }
    public JsonNode extractJson(String text) throws Exception { return provider.extractJson(text); }
    public AiProviderClient.SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches) {
        return provider.completeWithSearch(system, user, maxTokens, maxSearches);
    }
}