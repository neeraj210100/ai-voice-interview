package com.example.interviewer;

import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

/** Timeouts for all AI provider HTTP calls; web research can take a while. */
@Configuration
public class RestClientConfig {

    @Bean
    RestClientCustomizer aiTimeoutCustomizer() {
        return builder -> {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(10_000);
            factory.setReadTimeout(180_000);
            builder.requestFactory(factory);
        };
    }
}
