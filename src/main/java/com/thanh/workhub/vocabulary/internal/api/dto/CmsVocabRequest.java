package com.thanh.workhub.vocabulary.internal.api.dto;

import java.util.List;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

/** Full replacement payload; snake_case matches TingTing CMS. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CmsVocabRequest(
        @NotBlank @Size(max = 100) String hanzi,
        @NotNull @Size(max = 300) String pinyin,
        @NotNull @Size(max = 2000) String meaningVi,
        @NotNull @Size(max = 100) String partOfSpeech,
        @NotNull @Size(max = 4000) String shortNote,
        @NotNull @Min(1) @Max(9) Integer hskLevel,
        @Positive Integer orderInLevel,
        @NotNull @Pattern(regexp = "draft|live") String status,
        @NotNull @Size(max = 2048) String audioUrl,
        @NotNull @Size(max = 4000) String hanVietMeaning,
        @NotNull @Size(max = 100) List<@NotNull @Valid CharacterInfo> characters,
        @NotNull @Size(max = 50) List<@NotNull @Valid Example> examples,
        @PositiveOrZero Long revision) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CharacterInfo(
            @JsonProperty("char") @NotBlank @Size(max = 10) String character,
            @NotNull @Size(max = 100) String hanViet,
            @NotNull @Size(max = 1000) String meaning,
            @NotNull @Size(max = 30) List<@NotNull @Valid Component> components,
            @NotNull @Size(max = 2000) String mnemonic) {}

    public record Component(
            @JsonProperty("char") @NotBlank @Size(max = 10) String character,
            @NotNull @Size(max = 100) String name,
            @NotNull @Size(max = 1000) String meaning) {}

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Example(
            @NotBlank @Size(max = 2000) String hanzi,
            @NotNull @Size(max = 4000) String pinyin,
            @NotNull @Size(max = 4000) String meaningVi,
            @NotNull @Size(max = 2000) String note) {}
}
