package com.thanh.workhub.transcript.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Gọi Groq chat completions với structured output (JSON schema strict). */
@Component
class GroqChatClient {
    private static final Logger log = LoggerFactory.getLogger(GroqChatClient.class);
    private static final int MAX_ATTEMPTS = 4;
    private static final long BASE_BACKOFF_MS = 1000;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectMapper mapper;
    private final String apiKey;

    GroqChatClient(ObjectMapper mapper, @Value("${app.transcript.groq-api-key:}") String apiKey) {
        this.mapper = mapper;
        this.apiKey = apiKey;
    }

    boolean configured() {
        return !apiKey.isBlank();
    }

    /** Tự thử lại khi Groq quá tải/giới hạn (429/5xx) hoặc lỗi mạng, không vượt quá deadline. */
    JsonNode generate(String model, String instructions, String input, Map<String, Object> schema,
                      long deadline, Duration timeout) throws IOException {
        var request = Map.of(
                "model", model,
                "temperature", 0,
                "messages", List.of(
                        Map.of("role", "system", "content", instructions),
                        Map.of("role", "user", "content", input)),
                "response_format", Map.of("type", "json_schema", "json_schema",
                        Map.of("name", "result", "strict", true, "schema", schema)));
        for (int attempt = 1; ; attempt++) {
            try {
                return generatedJson(mapper, post(request, deadline, timeout));
            } catch (RestClientResponseException | ResourceAccessException e) {
                int status = e instanceof RestClientResponseException r ? r.getStatusCode().value() : 0;
                if (attempt >= MAX_ATTEMPTS || !retryable(status)) throw e;
                long backoff = BASE_BACKOFF_MS * (1L << (attempt - 1));
                backoff += ThreadLocalRandom.current().nextLong(backoff / 2 + 1);
                // Groq giới hạn token/phút: 429 kèm retry-after (giây) cho biết khi nào quota hồi lại.
                if (e instanceof RestClientResponseException r && r.getResponseHeaders() != null) {
                    backoff = Math.max(backoff, retryAfterMillis(r.getResponseHeaders().getFirst("retry-after")));
                }
                if (System.nanoTime() + Duration.ofMillis(backoff).toNanos() >= deadline) throw e;
                log.info("Groq model {} failed (HTTP {}), retry {}/{} in {} ms",
                        model, status == 0 ? "network" : status, attempt, MAX_ATTEMPTS - 1, backoff);
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    static long retryAfterMillis(String header) {
        if (header == null) return 0;
        try {
            return (long) Math.ceil(Double.parseDouble(header.strip()) * 1000);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static boolean retryable(int status) {
        return status == 0 || status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private JsonNode post(Map<String, Object> request, long deadline, Duration timeout) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new IOException("Transcript deadline exceeded");
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofNanos(Math.min(timeout.toNanos(), remaining)));
        return RestClient.builder().requestFactory(factory).build().post()
                .uri("https://api.groq.com/openai/v1/chat/completions")
                .headers(headers -> headers.setBearerAuth(apiKey))
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
    }

    static JsonNode generatedJson(ObjectMapper mapper, JsonNode response) throws IOException {
        JsonNode choice = response == null ? null : response.at("/choices/0");
        if (choice == null || !"stop".equals(choice.path("finish_reason").asText())) {
            throw new IOException("Groq did not complete generation");
        }
        JsonNode content = choice.at("/message/content");
        if (!content.isTextual()) throw new IOException("Groq returned no content");
        JsonNode result = mapper.readTree(content.textValue());
        if (result == null || !result.isObject()) throw new IOException("Groq returned no JSON object");
        return result;
    }
}
