package com.example.interviewer;

import com.example.interviewer.service.GeminiClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiClientTest {

    @Test
    void sendsPromptToGeminiAndReturnsGeneratedText() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiClient client = new GeminiClient(builder, "test-gemini-key", "gemini-test", "https://generativelanguage.googleapis.com");
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-gemini-key"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"systemInstruction":{"parts":[{"text":"system prompt"}]},
                         "contents":[{"role":"user","parts":[{"text":"user prompt"}]}],
                         "generationConfig":{"maxOutputTokens":128}}
                        """))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"generated answer"}]}}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("generated answer", client.complete("system prompt", "user prompt", 128));
        server.verify();
    }

    @Test
    void returnsGroundedSourcesForWebResearch() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiClient client = new GeminiClient(builder, "test-gemini-key", "gemini-test", "https://generativelanguage.googleapis.com");
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"tools":[{"google_search":{}}]}
                        """))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"{\\"items\\":[]}"}]},
                         "groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/interview","title":"Example"}}]}}]}
                        """, MediaType.APPLICATION_JSON));

        var result = client.completeWithSearch("system prompt", "research prompt", 256, 8);

        assertEquals("{\"items\":[]}", result.text());
        assertEquals(1, result.sources().size());
        assertEquals("https://example.com/interview", result.sources().get(0).url());
        server.verify();
    }

    @Test
    void resolvesGeminiGroundingRedirectUrlsToTheOriginalPage() throws Exception {
        HttpServer redirector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        redirector.createContext("/grounding-api-redirect/token", exchange -> {
            exchange.getResponseHeaders().add("Location", "https://www.example.com/interview-questions?utm_source=gemini");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        redirector.start();
        try {
            String redirectUrl = "http://127.0.0.1:" + redirector.getAddress().getPort() + "/grounding-api-redirect/token";
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            GeminiClient client = new GeminiClient(builder, "test-gemini-key", "gemini-test", "https://generativelanguage.googleapis.com");
            server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                    .andRespond(withSuccess("""
                            {"candidates":[{"content":{"parts":[{"text":"{\\"items\\":[]}"}]},
                             "groundingMetadata":{"groundingChunks":[{"web":{"uri":"%s","title":"Example"}}]}}]}
                            """.formatted(redirectUrl), MediaType.APPLICATION_JSON));

            var result = client.completeWithSearch("system prompt", "research prompt", 256, 8);

            assertEquals(1, result.sources().size());
            assertEquals("https://www.example.com/interview-questions?utm_source=gemini", result.sources().get(0).url());
            assertEquals("Example", result.sources().get(0).title());
        } finally {
            redirector.stop(0);
        }
    }

    @Test
    void ignoresGeminiThoughtParts() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GeminiClient client = new GeminiClient(builder, "test-gemini-key", "gemini-test", "https://generativelanguage.googleapis.com");
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[
                          {"text":"internal reasoning {not json}","thought":true},
                          {"text":"real answer"}]}}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("real answer", client.complete("system prompt", "user prompt", 128));
    }
}