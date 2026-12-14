package com.example.interviewer;

import com.example.interviewer.service.AiProviderRouter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class GeminiConfigurationTest {

    @Autowired
    private AiProviderRouter ai;

    @DynamicPropertySource
    static void configureGemini(DynamicPropertyRegistry registry) {
        registry.add("AI_PROVIDER", () -> "gemini");
        registry.add("GEMINI_API_KEY", () -> "test-gemini-api-key");
    }

    @Test
    void selectsGeminiWhenConfigured() {
        assertTrue(ai.enabled());
        assertEquals("Google Gemini", ai.displayName());
        assertEquals("GEMINI_API_KEY", ai.apiKeyEnvironmentVariable());
    }
}