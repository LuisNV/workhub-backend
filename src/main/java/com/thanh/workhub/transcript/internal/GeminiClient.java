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

/** Gọi Gemini generateContent với structured output; dùng cho giải thích từ (output dài). */
@Component
class GeminiClient {
    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    private static final int MAX_ATTEMPTS = 4;
    private static final long BASE_BACKOFF_MS = 1000;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ObjectMapper mapper;
    private final String apiKey;

    GeminiClient(ObjectMapper mapper, @Value("${app.transcript.gemini-api-key:}") String apiKey) {
        this.mapper = mapper;
        this.apiKey = apiKey;
    }

    boolean configured() {
        return !apiKey.isBlank();
    }

    /** Tự thử lại khi Gemini quá tải (429/5xx, ví dụ 503 UNAVAILABLE) hoặc lỗi mạng, không vượt quá deadline. */
    JsonNode generate(String model, String instructions, String input, Map<String, Object> schema,
                      long deadline, Duration timeout) throws IOException {
        var request = Map.of(
                "contents", List.of(Map.of("role", "user", "parts",
                        List.of(Map.of("text", instructions), Map.of("text", input)))),
                "generationConfig", Map.of("responseMimeType", "application/json", "responseJsonSchema", schema));
        for (int attempt = 1; ; attempt++) {
            try {
                return generatedJson(mapper, post(model, request, deadline, timeout));
            } catch (RestClientResponseException | ResourceAccessException e) {
                int status = e instanceof RestClientResponseException r ? r.getStatusCode().value() : 0;
                if (attempt >= MAX_ATTEMPTS || !GroqChatClient.retryable(status)) throw e;
                long backoff = BASE_BACKOFF_MS * (1L << (attempt - 1));
                backoff += ThreadLocalRandom.current().nextLong(backoff / 2 + 1);
                if (System.nanoTime() + Duration.ofMillis(backoff).toNanos() >= deadline) throw e;
                log.info("Gemini model {} failed (HTTP {}), retry {}/{} in {} ms",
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

    private JsonNode post(String model, Map<String, Object> request, long deadline, Duration timeout)
            throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new IOException("Transcript deadline exceeded");
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofNanos(Math.min(timeout.toNanos(), remaining)));
        return RestClient.builder().requestFactory(factory).build().post()
                .uri("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
    }

    static JsonNode generatedJson(ObjectMapper mapper, JsonNode response) throws IOException {
        JsonNode candidate = response == null ? null : response.at("/candidates/0");
        if (candidate == null || !"STOP".equals(candidate.path("finishReason").asText())) {
            throw new IOException("Gemini did not complete generation");
        }
        var text = new StringBuilder();
        for (JsonNode part : candidate.at("/content/parts")) {
            if (!part.path("thought").asBoolean()) text.append(part.path("text").asText(""));
        }
        JsonNode result = mapper.readTree(text.toString());
        if (result == null || !result.isObject()) throw new IOException("Gemini returned no JSON object");
        return result;
    }
}
