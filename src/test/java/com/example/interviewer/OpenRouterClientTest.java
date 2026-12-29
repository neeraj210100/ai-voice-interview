package com.example.interviewer;

import com.example.interviewer.service.OpenRouterClient;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenRouterClientTest {

    @Test
    void sendsPromptToOpenRouterAndReturnsGeneratedText() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpenRouterClient client = new OpenRouterClient(builder, "test-openrouter-key", "openai/gpt-4o-mini", "https://openrouter.ai/api/v1");
        server.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-openrouter-key"))
                .andExpect(header("X-Title", "ai-interviewer"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"model":"openai/gpt-4o-mini","max_tokens":160,"reasoning":{"effort":"low"},
                         "messages":[{"role":"system","content":"system prompt"},
                                     {"role":"user","content":"user prompt"}]}
                        """))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"generated answer"}}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("generated answer", client.complete("system prompt", "user prompt", 128));
        server.verify();
    }

    @Test
    void enablesWebSearchPluginAndCollectsCitedSources() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpenRouterClient client = new OpenRouterClient(builder, "test-openrouter-key", "openai/gpt-4o-mini", "https://openrouter.ai/api/v1");
        server.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-openrouter-key"))
                .andExpect(content().json("""
                        {"plugins":[{"id":"web","max_results":8}]}
                        """))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"{\\"items\\":[]}",
                          "annotations":[
                            {"type":"url_citation","url_citation":{"url":"https://example.com/interview","title":"Example"}},
                            {"type":"url_citation","url_citation":{"url":"https://example.com/other","title":"Other"}},
                            {"type":"url_citation","url_citation":{"url":"https://example.com/interview","title":"Duplicate"}}
                          ]}}]}
                        """, MediaType.APPLICATION_JSON));

        var result = client.completeWithSearch("system prompt", "research prompt", 256, 8);

        assertEquals("{\"items\":[]}", result.text());
        assertEquals(2, result.sources().size());
        assertEquals("https://example.com/interview", result.sources().get(0).url());
        assertEquals("Example", result.sources().get(0).title());
        assertEquals("https://example.com/other", result.sources().get(1).url());
        server.verify();
    }

    @Test
    void retriesOnceWithLargerBudgetWhenReasoningLeavesContentEmpty() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OpenRouterClient client = new OpenRouterClient(builder, "test-openrouter-key", "openrouter/free", "https://openrouter.ai/api/v1");
        server.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(content().json("""
                        {"max_tokens":160}
                        """))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":""},"finish_reason":"length"}],
                         "usage":{"completion_tokens_details":{"reasoning_tokens":160}}}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(content().json("""
                        {"max_tokens":2560}
                        """))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"{\\"ok\\":true}"},"finish_reason":"stop"}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("{\"ok\":true}", client.complete("system prompt", "user prompt", 128));
        server.verify();
    }
}
