package com.thanh.workhub.lesson.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

final class LessonModels {
    private LessonModels() {}

    record Content(
            @NotBlank @Size(max = 200) String title,
            @JsonProperty("cover_text") @NotNull @Size(max = 16) String coverText,
            @NotBlank String topic,
            @JsonProperty("hsk_level") @NotNull @Min(1) @Max(6) Integer hskLevel,
            @JsonProperty("cover_gradient") @NotNull @Min(0) @Max(6) Integer coverGradient,
            @NotNull @Pattern(regexp = "draft|live") String status,
            @JsonProperty("video_url") @NotNull @Size(max = 2048) String videoUrl,
            @JsonProperty("video_source") @NotNull @Pattern(regexp = "youtube|file") String videoSource,
            @Valid YouTube youtube,
            @JsonProperty("dictation_level") @NotBlank String dictationLevel,
            @NotNull @Size(max = 500) List<@NotNull @Valid Sentence> sentences,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @Positive Long revision) {
        Content {
            if (title != null) title = title.strip();
            if (coverText != null) coverText = coverText.strip();
        }

        Content withVideoUrl(String url) {
            return new Content(title, coverText, topic, hskLevel, coverGradient, status, url, videoSource,
                    youtube, dictationLevel, sentences, revision);
        }
    }

    record YouTube(
            @NotBlank @Size(max = 2048) String url,
            @JsonProperty("video_id") @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{11}") String videoId,
            @NotNull @Size(max = 500) String title,
            @JsonProperty("video_duration") Double videoDuration,
            @JsonProperty("clip_start") Double clipStart,
            @JsonProperty("clip_end") Double clipEnd) {}

    record Sentence(@NotBlank @Size(max = 100) String id, Double start, Double end,
                    @NotBlank @Size(max = 4000) String text, @NotNull @Size(max = 4000) String pinyin,
                    @NotNull @Size(max = 4000) String vi) {}

    record Detail(UUID id, long revision, String duration, @JsonProperty("listen_count") String listenCount,
                  @JsonProperty("media_duration_seconds") Double mediaDurationSeconds,
                  @JsonUnwrapped Content content) {}

    record Card(UUID id, long revision, String title, @JsonProperty("cover_text") String coverText, String topic,
                @JsonProperty("hsk_level") int hskLevel, @JsonProperty("cover_gradient") int coverGradient,
                String duration, @JsonProperty("listen_count") String listenCount, String status,
                @JsonProperty("video_source") String videoSource,
                @JsonProperty("sentence_count") int sentenceCount) {}

    record ListenRequest(@JsonProperty("playback_id") @NotNull UUID playbackId) {}

    record ListenCount(@JsonProperty("listen_count") String listenCount) {}

    record Page(List<Card> items, int page, int size, long totalItems, long totalPages) {}
}
