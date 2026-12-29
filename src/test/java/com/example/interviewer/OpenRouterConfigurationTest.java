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
class OpenRouterConfigurationTest {

    @Autowired
    private AiProviderRouter ai;

    @DynamicPropertySource
    static void configureOpenRouter(DynamicPropertyRegistry registry) {
        registry.add("AI_PROVIDER", () -> "openrouter");
        registry.add("OPENROUTER_API_KEY", () -> "test-openrouter-api-key");
    }

    @Test
    void selectsOpenRouterWhenConfigured() {
        assertTrue(ai.enabled());
        assertEquals("OpenRouter", ai.displayName());
        assertEquals("OPENROUTER_API_KEY", ai.apiKeyEnvironmentVariable());
    }
}
