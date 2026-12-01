package com.thanh.workhub.transcript.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class GeminiClient {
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

    JsonNode generate(String model, List<Map<String, Object>> parts, Map<String, Object> schema,
                      long deadline, Duration timeout) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new IOException("Transcript deadline exceeded");
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofNanos(Math.min(timeout.toNanos(), remaining)));
        var request = Map.of(
                "contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of("responseMimeType", "application/json", "responseJsonSchema", schema));
        JsonNode response = RestClient.builder().requestFactory(factory).build().post()
                .uri("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
        return generatedJson(mapper, response);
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
