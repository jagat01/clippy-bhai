package com.jagat.clippy.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HTTP plumbing: Spring {@link RestClient} on top of the JDK {@link HttpClient}, whose
 * async/IO work is dispatched to Java 21 virtual threads.
 */
@Configuration(proxyBeanMethods = false)
public class HttpClientConfig {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(6);

    @Bean(destroyMethod = "close")
    @Qualifier("httpVirtualThreads")
    ExecutorService httpVirtualThreads() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    @Qualifier("geminiRestClient")
    RestClient geminiRestClient(RestClient.Builder builder,
                                CompanionProperties properties,
                                @Qualifier("httpVirtualThreads") ExecutorService executor) {
        var gemini = properties.gemini();
        return builder.clone()
                .baseUrl(gemini.baseUrl())
                .requestFactory(requestFactory(executor, gemini.timeout()))
                .defaultHeader(HttpHeaders.USER_AGENT, "clippy-bhai/1.0")
                .build();
    }

    @Bean
    @Qualifier("elevenLabsRestClient")
    RestClient elevenLabsRestClient(RestClient.Builder builder,
                                    CompanionProperties properties,
                                    @Qualifier("httpVirtualThreads") ExecutorService executor) {
        var eleven = properties.elevenlabs();
        return builder.clone()
                .baseUrl(eleven.baseUrl())
                .requestFactory(requestFactory(executor, eleven.timeout()))
                .defaultHeader(HttpHeaders.USER_AGENT, "clippy-bhai/1.0")
                .build();
    }

    private static JdkClientHttpRequestFactory requestFactory(ExecutorService executor, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .executor(executor)
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient, executor);
        factory.setReadTimeout(readTimeout);
        return factory;
    }
}
