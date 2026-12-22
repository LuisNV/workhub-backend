package com.thanh.workhub.transcript.internal;

import static com.thanh.workhub.platform.web.ErrorCode.AI_SUGGEST_RATE_LIMITED;
import static com.thanh.workhub.platform.web.ErrorCode.AI_SUGGEST_UNAVAILABLE;

import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.TranscriptController.Decomposition;
import com.thanh.workhub.transcript.internal.TranscriptController.Example;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** AI gợi ý nội dung cho một từ trước khi thêm vào kho từ vựng (nút "Điền bằng AI" ở CMS). */
@RestController
class WordSuggestController {
    private static final Duration TIMEOUT = Duration.ofSeconds(45);
    private final WordExplainer explainer;
    private final Semaphore capacity = new Semaphore(4);

    WordSuggestController(WordExplainer explainer) {
        this.explainer = explainer;
    }

    @PostMapping("/api/v1/admin/vocab/ai-suggest")
    Suggestion suggest(@Valid @RequestBody SuggestRequest request) {
        if (!capacity.tryAcquire()) throw new ApiException(AI_SUGGEST_RATE_LIMITED);
        try {
            String hanzi = request.hanzi().strip();
            var context = request.context();
            var explanation = explainer.explainOne(hanzi,
                    context == null ? null : blankToNull(context.zh()),
                    context == null ? null : blankToNull(context.vi()),
                    System.nanoTime() + TIMEOUT.toNanos());
            if (explanation == null) throw new ApiException(AI_SUGGEST_UNAVAILABLE);
            return new Suggestion(hanzi, explanation.pinyin(), explanation.meaningVi(), explanation.hanViet(),
                    explanation.hskLevel(), explanation.wordType(), explanation.decomposition(),
                    explanation.examples());
        } catch (RestClientResponseException e) {
            log(e);
            throw new ApiException(e.getStatusCode().value() == 429 ? AI_SUGGEST_RATE_LIMITED : AI_SUGGEST_UNAVAILABLE);
        } catch (IOException | RestClientException | IllegalStateException e) {
            log(e);
            throw new ApiException(AI_SUGGEST_UNAVAILABLE);
        } finally {
            capacity.release();
        }
    }

    private static void log(Exception e) {
        LoggerFactory.getLogger(WordSuggestController.class).warn("AI word suggestion failed ({})",
                e.getClass().getSimpleName());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    record SuggestRequest(
            @NotBlank @Size(max = 12) @Pattern(regexp = "[\\p{IsHan}·]+", message = "hanzi chỉ gồm chữ Hán") String hanzi,
            @Valid Context context) {}

    record Context(@Size(max = 300) String zh, @Size(max = 500) String vi) {}

    /** Cùng tên trường với {@code vocabulary[]} của API transcript; trường nào AI không trả được là {@code null}. */
    record Suggestion(String hanzi, String pinyin, String meaningVi, String hanViet, Integer hskLevel,
                      String wordType, List<Decomposition> decomposition, List<Example> examples) {}
}
