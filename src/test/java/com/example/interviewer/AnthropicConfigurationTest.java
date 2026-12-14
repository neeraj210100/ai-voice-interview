package com.example.interviewer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class AnthropicConfigurationTest {

    private static final String TEST_API_KEY = "test-anthropic-api-key";

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void configureApiKey(DynamicPropertyRegistry registry) {
        registry.add("ANTHROPIC_API_KEY", () -> TEST_API_KEY);
    }

    @Test
    void usesAnthropicApiKeyFromEnvironment() {
        String configuredKey = environment.getProperty("anthropic.api-key");
        assertEquals(TEST_API_KEY, environment.resolveRequiredPlaceholders(configuredKey));
    }
}