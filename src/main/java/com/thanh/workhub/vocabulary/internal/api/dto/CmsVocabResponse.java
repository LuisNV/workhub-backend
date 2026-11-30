package com.thanh.workhub.vocabulary.internal.api.dto;

import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabRequest.CharacterInfo;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabRequest.Example;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CmsVocabResponse(UUID id, String hanzi, String pinyin, String meaningVi,
        String partOfSpeech, String shortNote, int hskLevel, Integer orderInLevel,
        String status, String audioUrl, String hanVietMeaning,
        List<CharacterInfo> characters, List<Example> examples, long revision) {}
