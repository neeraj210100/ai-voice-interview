package com.example.interviewer.service;

import com.example.interviewer.model.Models.Source;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

public interface AiProviderClient {

    record SearchResult(String text, List<Source> sources) {}

    String id();
    String displayName();
    String apiKeyEnvironmentVariable();
    boolean enabled();
    String complete(String system, String user, int maxTokens);
    SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches);

    default JsonNode completeJson(String system, String user, int maxTokens) throws Exception {
        String text = complete(system + "\nRespond with a single valid JSON object only. No prose, no markdown fences.", user, maxTokens);
        return extractJson(text);
    }

    default JsonNode extractJson(String text) throws Exception {
        int start = text.indexOf('{'), end = text.lastIndexOf('}');
        if (start < 0 || end <= start) throw new IllegalStateException("Model did not return JSON");
        return new ObjectMapper().readTree(text.substring(start, end + 1));
    }
}