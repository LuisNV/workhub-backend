package com.thanh.workhub.transcript.internal;

import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
class SpeechTranscriber {
    private static final long MAX_INLINE_AUDIO_BYTES = 12L * 1024 * 1024;
    private static final String INSTRUCTIONS = """
            Chép chính xác lời nói tiếng Trung trong đoạn audio. Chia thành các câu ngắn.
            start và end là số giây tính từ đầu tệp audio này, không phải video gốc.
            Chỉ ghi lời thoại tiếng Trung nghe được. Bỏ qua tiếng nền và không đoán nội dung.
            Nếu không nghe được lời thoại tiếng Trung, trả segments là mảng rỗng.
            """;
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object", "required", List.of("segments"), "properties", Map.of(
                    "segments", Map.of("type", "array", "items", Map.of(
                            "type", "object", "required", List.of("start", "end", "text"), "properties", Map.of(
                                    "start", Map.of("type", "number"), "end", Map.of("type", "number"),
                                    "text", Map.of("type", "string"))))));
    private final GeminiClient gemini;
    private final String model;

    SpeechTranscriber(GeminiClient gemini,
                      @Value("${app.transcript.speech-model:gemini-3.8-flash}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    void requireConfigured() {
        if (!gemini.configured()) {
            throw new ApiException(TRANSCRIPT_UNAVAILABLE, "Máy chủ chưa cấu hình nhận dạng giọng nói");
        }
    }

    List<Cue> transcribe(Path audio, double from, double to, long deadline) {
        try {
            if (Files.size(audio) > MAX_INLINE_AUDIO_BYTES) throw new ApiException(TRANSCRIPT_TOO_LONG);
            String data = Base64.getEncoder().encodeToString(Files.readAllBytes(audio));
            JsonNode response = gemini.generate(model, List.of(Map.of("text", INSTRUCTIONS),
                    Map.of("inlineData", Map.of("mimeType", "audio/mpeg", "data", data))),
                    SCHEMA, deadline, Duration.ofSeconds(75));
            return speechCues(response, from, to);
        } catch (IOException | RestClientException e) {
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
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
