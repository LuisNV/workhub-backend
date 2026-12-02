package com.thanh.workhub.transcript.internal;

import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class SpeechTranscriber {
    static final long MAX_MEDIA_BYTES = 24_000_000;
    private final String apiKey;
    private final String model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    SpeechTranscriber(@Value("${app.transcript.groq-api-key:}") String apiKey,
                      @Value("${app.transcript.speech-model:whisper-large-v3}") String model) {
        this.apiKey = apiKey;
        this.model = model;
    }

    void requireConfigured() {
        if (apiKey.isBlank()) {
            throw new ApiException(TRANSCRIPT_UNAVAILABLE, "Máy chủ chưa cấu hình Groq để nhận dạng giọng nói");
        }
    }

    List<Cue> transcribe(Path audio, double from, double to, long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofNanos(Math.min(Duration.ofSeconds(75).toNanos(), remaining)));
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new FileSystemResource(audio));
        body.add("model", model);
        body.add("language", "zh");
        body.add("response_format", "verbose_json");
        body.add("timestamp_granularities[]", "segment");
        body.add("temperature", "0");
        JsonNode response;
        try {
            response = RestClient.builder().requestFactory(factory).build().post()
                    .uri("https://api.groq.com/openai/v1/audio/transcriptions")
                    .headers(headers -> headers.setBearerAuth(apiKey))
                    .contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve()
                    .onStatus(status -> status.value() == 413,
                            (request, result) -> { throw new ApiException(TRANSCRIPT_TOO_LONG); })
                    .onStatus(status -> status.value() == 429,
                            (request, result) -> { throw new ApiException(TRANSCRIPT_UNAVAILABLE,
                                    "Groq đang giới hạn lượt nhận dạng. Vui lòng thử lại sau."); })
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
        return speechCues(response, from, to);
    }

    static List<Cue> speechCues(JsonNode response, double from, double to) {
        if (response == null) throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        JsonNode segments = response.path("segments");
        if (!segments.isArray()) {
            JsonNode text = response.path("text");
            if (text.isTextual() && text.asText().isBlank()) return List.of();
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
        List<Cue> cues = new ArrayList<>();
        for (JsonNode segment : segments) {
            if (!segment.path("start").isNumber()) continue;
            double start = from + segment.path("start").asDouble();
            Double end = segment.path("end").isNumber() ? from + segment.path("end").asDouble() : null;
            TranscriptService.addCue(cues, start, end, segment.path("text").asText(""), from, to);
        }
        return TranscriptService.sorted(cues);
    }
}
