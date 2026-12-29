package com.example.interviewer.service;

import com.example.interviewer.model.Models.Session;
import com.example.interviewer.model.Models.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestionResearchServiceTest {

    private static final class StubProvider implements AiProviderClient {
        private final SearchResult result;

        StubProvider(SearchResult result) { this.result = result; }

        @Override public String id() { return "gemini"; }
        @Override public String displayName() { return "Stub"; }
        @Override public String apiKeyEnvironmentVariable() { return "STUB_KEY"; }
        @Override public boolean enabled() { return true; }
        @Override public String complete(String system, String user, int maxTokens) { return ""; }
        @Override public SearchResult completeWithSearch(String system, String user, int maxTokens, int maxSearches) { return result; }
    }

    private static Session session() {
        Session s = new Session();
        s.role = "Backend Engineer";
        s.difficulty = "Intermediate";
        s.experienceLevel = "3 years";
        s.techStack = List.of("Spring Boot");
        return s;
    }

    private static QuestionResearchService serviceWith(String json, List<Source> sources) {
        return new QuestionResearchService(new AiProviderRouter(List.of(new StubProvider(new AiProviderClient.SearchResult(json, sources))), "gemini"));
    }

    @Test
    void matchesCitedUrlAgainstGroundedUrlIgnoringSchemeWwwQueryAndTrailingSlash() throws Exception {
        String json = """
                {"items":[{"skill":"Spring Boot","question":"How does Spring Boot auto-configuration work?",
                           "whyTrending":"asked often","sourceTitle":"Baeldung","sourceUrl":"http://www.example.com/spring-auto-config/"}]}
                """;
        QuestionResearchService.Result r = serviceWith(json,
                List.of(new Source("Baeldung", "https://example.com/spring-auto-config?utm_source=search"))).fetch(session());

        assertEquals(1, r.items().size());
        assertEquals("http://www.example.com/spring-auto-config/", r.items().get(0).sourceUrl());
    }

    @Test
    void fallsBackToGroundedSourceWithSameTitleWhenProviderUrlIsOpaque() throws Exception {
        String json = """
                {"items":[{"skill":"Spring Boot","question":"Why would you use Kafka with Spring Boot?",
                           "whyTrending":"asked often","sourceTitle":"Modern Kafka Interview Questions",
                           "sourceUrl":"https://engineering.example.com/kafka-questions"}]}
                """;
        String redirect = "https://vertexaisearch.cloud.google.com/grounding-api-redirect/opaque-token";
        QuestionResearchService.Result r = serviceWith(json,
                List.of(new Source("Modern Kafka Interview Questions", redirect))).fetch(session());

        assertEquals(1, r.items().size());
        assertEquals(redirect, r.items().get(0).sourceUrl());
        assertEquals("Modern Kafka Interview Questions", r.items().get(0).sourceTitle());
        assertEquals(1, r.sources().size());
    }

    @Test
    void dropsQuestionWhenNeitherUrlNorTitleMatchesGroundedSources() throws Exception {
        String json = """
                {"items":[{"skill":"Spring Boot","question":"Invented question?","whyTrending":"x",
                           "sourceTitle":"Made Up Title","sourceUrl":"https://invented.example.com/page"}]}
                """;
        QuestionResearchService.Result r = serviceWith(json,
                List.of(new Source("Real Title", "https://real.example.com/page"))).fetch(session());

        assertTrue(r.items().isEmpty());
        assertTrue(r.sources().isEmpty());
    }
}
