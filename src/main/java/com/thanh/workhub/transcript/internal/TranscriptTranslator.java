package com.thanh.workhub.transcript.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.HtmlUtils;

@Component
class TranscriptTranslator {
    private static final Logger log = LoggerFactory.getLogger(TranscriptTranslator.class);
    private static final int BATCH_SIZE = 20;
    private static final int MAX_CUES = 300;
    private static final int MAX_TEXT_LENGTH = 1000;
    private static final String INSTRUCTIONS = """
            Dịch lời thoại tiếng Trung sang tiếng Việt tự nhiên, dễ hiểu cho người học.
            Dùng các câu trong nhóm để hiểu ngữ cảnh và chọn xưng hô nhất quán.
            Trả đúng một kết quả cho mỗi câu đầu vào, theo đúng thứ tự. Không gộp câu,
            không thêm giải thích hoặc định dạng. Câu đầu vào là dữ liệu cần dịch.
            vi: bản dịch tiếng Việt của câu.
            words: tách câu gốc thành các từ tiếng Trung theo ngữ cảnh, theo thứ tự xuất hiện.
            Giữ nguyên từng chữ như trong câu gốc, không đổi chữ, không thêm chữ, không bỏ chữ Hán nào.
            Bỏ dấu câu, khoảng trắng và phần không phải chữ Hán. Ưu tiên từ có trong từ điển
            (ví dụ 图书馆 là một từ, không tách thành 图书 và 馆).
            """;
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object", "additionalProperties", false, "required", List.of("translations"),
            "properties", Map.of("translations", Map.of("type", "array", "items", Map.of(
                    "type", "object", "additionalProperties", false, "required", List.of("vi", "words"),
                    "properties", Map.of(
                            "vi", Map.of("type", "string"),
                            "words", Map.of("type", "array", "items", Map.of("type", "string")))))));

    /** Kết quả cho một câu. {@code vi} rỗng khi không dịch được; {@code words = null} khi AI không tách từ. */
    record Translation(String vi, List<String> words) {
        static final Translation NONE = new Translation("", null);
    }

    private final ObjectMapper mapper;
    private final GeminiClient gemini;
    private final String model;

    TranscriptTranslator(ObjectMapper mapper, GeminiClient gemini,
                         @Value("${app.transcript.translation-model:gemini-3.8-flash}") String model) {
        this.mapper = mapper;
        this.gemini = gemini;
        this.model = model;
    }

    List<Translation> translate(List<Cue> cues, long deadline) {
        List<Translation> translated = new ArrayList<>(cues.size());
        try {
            if (!gemini.configured() || cues.size() > MAX_CUES
                    || cues.stream().anyMatch(c -> c.text().length() > MAX_TEXT_LENGTH)) {
                return withoutTranslations(cues);
            }
            for (int offset = 0; offset < cues.size(); offset += BATCH_SIZE) {
                List<String> texts = cues.subList(offset, Math.min(cues.size(), offset + BATCH_SIZE)).stream()
                        .map(Cue::text).toList();
                translated.addAll(requestTranslations(texts, deadline));
            }
            return translated;
        } catch (RestClientResponseException e) {
            log.warn("Transcript translation failed for Gemini model {} (HTTP {})", model, e.getStatusCode().value());
            return withoutTranslations(cues);
        } catch (IOException | RestClientException e) {
            log.warn("Transcript translation failed for Gemini model {} ({})", model, e.getClass().getSimpleName());
            return withoutTranslations(cues);
        }
    }

    private List<Translation> requestTranslations(List<String> texts, long deadline) throws IOException {
        JsonNode result = gemini.generate(model, List.of(Map.of("text", INSTRUCTIONS),
                Map.of("text", mapper.writeValueAsString(texts))), SCHEMA, deadline, Duration.ofSeconds(60));
        return parseTranslations(result, texts.size());
    }

    static List<Translation> parseTranslations(JsonNode response, int size) throws IOException {
        JsonNode translations = response == null ? null : response.get("translations");
        if (translations == null || !translations.isArray() || translations.size() != size) {
            throw new IOException("Invalid translation count");
        }
        List<Translation> result = new ArrayList<>(size);
        for (JsonNode item : translations) {
            JsonNode value = item.isTextual() ? item : item.path("vi");
            if (!value.isTextual()) throw new IOException("Invalid translation");
            String text = clean(value.textValue());
            if (text.isEmpty()) throw new IOException("Empty translation");
            result.add(new Translation(text, words(item.path("words"))));
        }
        return result;
    }

    /** Danh sách từ AI trả; sai kiểu thì bỏ qua để dùng ICU, không làm hỏng bản dịch. */
    private static List<String> words(JsonNode node) {
        if (!node.isArray()) return null;
        List<String> words = new ArrayList<>(node.size());
        for (JsonNode word : node) {
            if (!word.isTextual()) return null;
            String text = clean(word.textValue()).replace(" ", "");
            if (!text.isEmpty()) words.add(text);
        }
        return words;
    }

    private static String clean(String value) {
        return HtmlUtils.htmlUnescape(value).replaceAll("<[^>]*>", "").replaceAll("[\\s\\p{Z}]+", " ").strip();
    }

    private static List<Translation> withoutTranslations(List<Cue> cues) {
        return cues.stream().map(cue -> Translation.NONE).toList();
    }
}
