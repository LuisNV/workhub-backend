package com.thanh.workhub.transcript.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin")
class TranscriptController {
    private final TranscriptService service;

    TranscriptController(TranscriptService service) {
        this.service = service;
    }

    @PostMapping("/youtube/transcripts")
    Result transcript(@Valid @RequestBody Request request) {
        return service.transcript(request);
    }

    @PostMapping(value = "/audio/transcripts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Result audioTranscript(@RequestParam("file") MultipartFile file,
                           @RequestParam(defaultValue = "false") boolean translate) {
        return service.transcript(file, translate);
    }

    record Request(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{11}") String videoId,
                   @NotNull @Pattern(regexp = "zh") String language, Double start, Double end, Boolean translate) {
        /** Không gửi {@code translate} thì mặc định dịch; muốn tắt phải gửi {@code false}. */
        Request {
            translate = translate == null || translate;
        }

        Request(String videoId, String language, Double start, Double end) {
            this(videoId, language, start, end, false);
        }
    }

    record Cue(double start, Double end, String text, String pinyin,
               @JsonInclude(JsonInclude.Include.NON_NULL) String vi,
               @JsonInclude(JsonInclude.Include.NON_NULL) List<Word> words) {
        Cue(double start, Double end, String text, String pinyin) {
            this(start, end, text, pinyin, null, null);
        }

        Cue withTranslation(String vietnamese, List<Word> words) {
            return new Cue(start, end, text, pinyin, vietnamese, words);
        }
    }

    /** Một từ trong câu theo thứ tự xuất hiện; {@code hsk = null} khi từ không có trong từ điển HSK. */
    record Word(String text, String pinyin, HskWord hsk) {}

    record HskWord(int level, int entryNumber, String hanzi, String pinyin, String meaningVi) {}

    /**
     * Từ chưa có trong từ điển HSK, không trùng lặp, theo số lần xuất hiện giảm dần. Các trường từ
     * {@code meaningVi} trở đi do AI sinh: là {@code null} khi AI không giải thích được từ đó.
     * {@code hskLevel} là cấp AI ước lượng, {@code null} nếu từ không thuộc HSK.
     */
    record VocabularyItem(String hanzi, String pinyin, int count, String meaningVi, String hanViet, Integer hskLevel,
                          String wordType, List<Decomposition> decomposition, List<Example> examples) {}

    /** Chiết tự một chữ, cùng định dạng với màn chi tiết từ HSK. */
    record Decomposition(String character, String hanViet, String layoutVi, List<Component> components,
                         String mnemonicVi) {}

    record Component(String character, String hanViet, String meaningVi) {}

    record Example(String sentenceZh, String pinyin, String translationVi) {}

    record Result(String source, String language, List<Cue> cues,
                  @JsonInclude(JsonInclude.Include.NON_NULL) List<VocabularyItem> vocabulary) {
        Result(String source, String language, List<Cue> cues) {
            this(source, language, cues, null);
        }
    }
}
