package com.thanh.workhub.transcript.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.transcript.internal.TranscriptController.Component;
import com.thanh.workhub.transcript.internal.TranscriptController.Decomposition;
import com.thanh.workhub.transcript.internal.TranscriptController.Example;
import com.thanh.workhub.transcript.internal.TranscriptController.VocabularyItem;

import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import com.thanh.workhub.transcript.internal.TranscriptController.Result;
import com.thanh.workhub.transcript.internal.TranscriptController.Word;
import com.thanh.workhub.transcript.internal.TranscriptTranslator.Translation;
import com.thanh.workhub.vocabulary.HskDictionary;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TranscriptVocabularyTest {
    private static final Map<String, HskDictionary.Entry> HSK = Map.of(
            "我", new HskDictionary.Entry(1, 230, "我", "wǒ", "tôi"),
            "喜欢", new HskDictionary.Entry(1, 245, "喜欢", "xǐhuan", "thích"),
            "图书馆", new HskDictionary.Entry(3, 863, "图书馆", "túshūguǎn", "thư viện"),
            "看书", new HskDictionary.Entry(1, 140, "看书", "kàn shū", "đọc sách"));
    private final WordExplainer explainer = mock(WordExplainer.class);
    private final TranscriptVocabulary vocabulary = new TranscriptVocabulary(words -> HSK.entrySet().stream()
            .filter(e -> words.contains(e.getKey())).collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)),
            explainer);

    @Test
    void acceptsAiWordsOnlyWhenTheyCoverTheSentenceVerbatim() {
        String text = "我喜欢在图书馆看书。";
        assertThat(TranscriptVocabulary.valid(text, List.of("我", "喜欢", "在", "图书馆", "看书"))).isTrue();
        assertThat(TranscriptVocabulary.valid(text, List.of("我", "喜欢", "图书馆", "看书"))).isFalse();     // thiếu 在
        assertThat(TranscriptVocabulary.valid(text, List.of("我", "爱", "在", "图书馆", "看书"))).isFalse();  // đổi chữ
        assertThat(TranscriptVocabulary.valid(text, List.of("喜欢", "我", "在", "图书馆", "看书"))).isFalse(); // sai thứ tự
        assertThat(TranscriptVocabulary.valid(text, List.of())).isFalse();
    }

    @Test
    void fallsBackToIcuAndMergesPiecesIntoHskWords() {
        assertThat(TranscriptVocabulary.icuTokens("我喜欢在图书馆看书。")).containsExactly("我", "喜欢", "在", "图书", "馆", "看书");
        var cue = new Cue(0, null, "我喜欢在图书馆看书。", "");
        var result = vocabulary.annotate(new Result("captions", "zh", List.of(cue, cue)),
                List.of(Translation.NONE, new Translation("Tôi thích đọc sách ở thư viện.", List.of("我", "错"))), 0);
        for (Cue annotated : result.cues()) {
            assertThat(annotated.words()).extracting(Word::text).containsExactly("我", "喜欢", "在", "图书馆", "看书");
        }
        assertThat(result.cues().get(0).vi()).isEmpty();
        assertThat(result.cues().get(1).vi()).isEqualTo("Tôi thích đọc sách ở thư viện.");
        assertThat(result.cues().get(0).words().get(2).hsk()).isNull();
        assertThat(result.cues().get(0).words().get(3).hsk().level()).isEqualTo(3);
        assertThat(result.vocabulary()).containsExactly(
                new VocabularyItem("在", "zài", 2, null, null, null, null, null, null));
    }

    @Test
    void skipsGeminiWordExplanationWhenTranslationFailedButKeepsLocalVocabulary() {
        var cue = new Cue(0, 2.0, "我喜欢在图书馆看书。", "");
        var result = vocabulary.annotate(new Result("speech", "zh", List.of(cue)),
                List.of(Translation.NONE), Long.MAX_VALUE);
        verifyNoInteractions(explainer);
        assertThat(result.cues()).singleElement().satisfies(annotated -> {
            assertThat(annotated.vi()).isEmpty();
            assertThat(annotated.words()).extracting(Word::text).containsExactly("我", "喜欢", "在", "图书馆", "看书");
            assertThat(annotated.words().getFirst().hsk().meaningVi()).isEqualTo("tôi");
        });
        assertThat(result.vocabulary()).extracting(VocabularyItem::hanzi).containsExactly("在");
    }

    @Test
    void summarizesWordsMissingFromHskWithAiExplanations() {
        var mascot = new WordExplainer.Explanation("jíxiángwù", "linh vật", "cát tường vật", null, "Danh từ",
                List.of(new Decomposition("吉", "cát", "Trên – dưới",
                        List.of(new Component("士", "sĩ", "kẻ sĩ"), new Component("口", "khẩu", "miệng")),
                        "Lời của kẻ sĩ là điều lành")),
                List.of(new Example("熊猫是这次比赛的吉祥物。", "Xióngmāo shì zhè cì bǐsài de jíxiángwù.",
                        "Gấu trúc là linh vật của cuộc thi lần này.")));
        when(explainer.explain(eq(List.of("吉祥物", "熊猫")), anyLong())).thenReturn(Map.of("吉祥物", mascot));
        var result = vocabulary.annotate(new Result("captions", "zh", List.of(
                        new Cue(0, null, "熊猫吉祥物", ""), new Cue(1, null, "我喜欢吉祥物", ""))),
                List.of(new Translation("a", List.of("熊猫", "吉祥物")), new Translation("b", List.of("我", "喜欢", "吉祥物"))), 0);
        assertThat(result.vocabulary()).containsExactly(
                new VocabularyItem("吉祥物", "jíxiángwù", 2, "linh vật", "cát tường vật", null, "Danh từ",
                        mascot.decomposition(), mascot.examples()),
                new VocabularyItem("熊猫", "xióng māo", 1, null, null, null, null, null, null));
    }

    @Test
    void parsesExplanationsAndDropsMalformedParts() throws Exception {
        var json = new ObjectMapper();
        var parsed = WordExplainer.parse(json.readTree("""
                {"items":[{"hanzi":"吉祥物","pinyin":"jíxiángwù","meaningVi":"linh vật","hanViet":"cát tường vật",
                  "hskLevel":12,"wordType":"Danh từ",
                  "decomposition":[{"character":"吉","hanViet":"cát","layoutVi":"Trên – dưới","mnemonicVi":"x",
                                    "components":[{"character":"口","hanViet":"","meaningVi":"miệng"},{"character":"士"}]},
                                   {"character":"猫","hanViet":"miêu","layoutVi":"","mnemonicVi":"","components":[]}],
                  "examples":[{"sentenceZh":"一","pinyin":"yī","translationVi":"1"},{"sentenceZh":"二","pinyin":"èr","translationVi":"2"},
                              {"sentenceZh":"三","pinyin":"sān","translationVi":"3"}]}]}
                """), List.of("吉祥物")).get("吉祥物");
        assertThat(parsed.hskLevel()).isNull();
        assertThat(parsed.decomposition()).containsExactly(new Decomposition("吉", "cát", "Trên – dưới",
                List.of(new Component("口", null, "miệng")), "x"));
        assertThat(parsed.examples()).hasSize(2);
        assertThatThrownBy(() -> WordExplainer.parse(json.readTree("{\"items\":[{\"hanzi\":\"别的\"}]}"), List.of("吉祥物")))
                .isInstanceOf(java.io.IOException.class);
    }
}
