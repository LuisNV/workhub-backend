package com.thanh.workhub.transcript.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/youtube")
class TranscriptController {
    private final TranscriptService service;

    TranscriptController(TranscriptService service) {
        this.service = service;
    }

    @PostMapping("/transcripts")
    Result transcript(@Valid @RequestBody Request request) {
        return service.transcript(request);
    }

    record Request(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{11}") String videoId,
                   @NotNull @Pattern(regexp = "zh") String language, Double start, Double end, boolean translate) {
        Request(String videoId, String language, Double start, Double end) {
            this(videoId, language, start, end, false);
        }
    }

    record Cue(double start, Double end, String text, String pinyin,
               @JsonInclude(JsonInclude.Include.NON_NULL) String vi) {
        Cue(double start, Double end, String text, String pinyin) {
            this(start, end, text, pinyin, null);
        }

        Cue withVietnamese(String vietnamese) {
            return new Cue(start, end, text, pinyin, vietnamese);
        }
    }

    record Result(String source, String language, List<Cue> cues) {}
}
