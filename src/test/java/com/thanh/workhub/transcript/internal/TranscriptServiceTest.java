package com.thanh.workhub.transcript.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import com.thanh.workhub.transcript.internal.TranscriptController.HskWord;
import com.thanh.workhub.transcript.internal.TranscriptController.Request;
import com.thanh.workhub.transcript.internal.TranscriptController.VocabularyItem;
import com.thanh.workhub.transcript.internal.TranscriptController.Word;
import com.thanh.workhub.transcript.internal.TranscriptTranslator.Translation;
import com.thanh.workhub.vocabulary.HskDictionary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TranscriptServiceTest {
    private static final String VIDEO = "q8Tz3mLr0Vk";
    private final ObjectMapper json = new ObjectMapper();
    private final YoutubeMedia youtube = mock(YoutubeMedia.class);
    private final SpeechTranscriber speech = mock(SpeechTranscriber.class);
    private final TranscriptTranslator translator = mock(TranscriptTranslator.class);
    private final TranscriptVocabulary vocabulary = new TranscriptVocabulary(words -> Map.of(
            "你好", new HskDictionary.Entry(1, 147, "你好", "nǐhǎo", "xin chào")),
            new WordExplainer(json, new GeminiClient(json, ""), "gemini-2.5-flash"));
    private final TranscriptService service = new TranscriptService(youtube, speech, translator, vocabulary, 300);

    @Test
    void prefersManualCaptionsAndKeepsOriginalFractionalTimes() throws Exception {
        when(youtube.metadata(any(), eq(VIDEO), anyLong())).thenReturn(json.readTree("""
                {"duration":900,"subtitles":{"zh-Hans":[{"ext":"json3"}]},
                 "automatic_captions":{"zh-orig":[{"ext":"json3"}]}}
                """));
        when(youtube.captions(any(), eq(VIDEO), eq("zh-Hans"), eq(false), anyLong()))
                .thenReturn(json.readTree("""
                {"events":[
                  {"tStartMs":259000,"segs":[{"utf8":"段外"}]},
                  {"tStartMs":267250,"dDurationMs":100000,"segs":[{"utf8":"<b>你好</b>"}]},
                  {"tStartMs":262500,"segs":[{"utf8":"&lt;i&gt;你好&lt;/i&gt;\\n"}]},
                  {"tStartMs":335000,"segs":[{"utf8":"段外"}]}]}
                """));
        var result = service.transcript(new Request(VIDEO, "zh", 260.5, 335.0));
        assertThat(result.source()).isEqualTo("captions");
        assertThat(result.language()).isEqualTo("zh-Hans");
        assertThat(result.cues()).containsExactly(new Cue(262.5, null, "你好", "nǐ hǎo"), new Cue(267.25, 335.0, "你好", "nǐ hǎo"));
        var response = json.readTree(json.writeValueAsString(result));
        assertThat(response.path("cues").get(0).path("pinyin").asText()).isEqualTo("nǐ hǎo");
        verify(youtube, never()).captions(any(), eq(VIDEO), anyString(), eq(true), anyLong());
        verifyNoInteractions(speech, translator);
    }

    @Test
    void addsVietnameseWhenRequestedAndKeepsCuesWithoutProviderKey() throws Exception {
        when(youtube.metadata(any(), eq(VIDEO), anyLong())).thenReturn(json.readTree("""
                {"duration":900,"subtitles":{"zh-Hans":[{"ext":"json3"}]}}
                """));
        when(youtube.captions(any(), eq(VIDEO), eq("zh-Hans"), eq(false), anyLong()))
                .thenReturn(json.readTree("""
                {"events":[{"tStartMs":262000,"segs":[{"utf8":"你好"}]}]}
                """));
        var original = new Cue(262, null, "你好", "nǐ hǎo");
        when(translator.translate(eq(List.of(original)), anyLong()))
                .thenReturn(List.of(new Translation("Chào bạn.", List.of("你好"))));
        var hello = new Word("你好", "nǐ hǎo", new HskWord(1, 147, "你好", "nǐhǎo", "xin chào"));
        var result = service.transcript(new Request(VIDEO, "zh", 260.0, 335.0, true));
        assertThat(result.cues()).containsExactly(original.withTranslation("Chào bạn.", List.of(hello)));
        assertThat(result.vocabulary()).isEmpty();
        assertThat(new TranscriptTranslator(json, new GeminiClient(json, ""), "gemini-2.5-flash").translate(List.of(original), Long.MAX_VALUE))
                .containsExactly(Translation.NONE);
        assertThat(TranscriptTranslator.parseTranslations(json.readTree("""
                {"translations":[{"vi":"Chào bạn.","words":["你好"]},{"vi":"Mười lăm tệ.","words":"x"}]}
                """), 2))
                .containsExactly(new Translation("Chào bạn.", List.of("你好")), new Translation("Mười lăm tệ.", null));
        assertThatThrownBy(() -> TranscriptTranslator.parseTranslations(json.readTree("{\"translations\":[]}"), 2))
                .isInstanceOf(java.io.IOException.class);
    }

    @Test
    void translatesByDefaultUnlessExplicitlyDisabled() throws Exception {
        assertThat(json.readValue("{\"videoId\":\"q8Tz3mLr0Vk\",\"language\":\"zh\"}", Request.class).translate()).isTrue();
        assertThat(json.readValue("{\"videoId\":\"q8Tz3mLr0Vk\",\"language\":\"zh\",\"translate\":null}", Request.class).translate()).isTrue();
        assertThat(json.readValue("{\"videoId\":\"q8Tz3mLr0Vk\",\"language\":\"zh\",\"translate\":false}", Request.class).translate()).isFalse();
    }

    @Test
    void omitsTranslationFieldsUnlessRequested() throws Exception {
        var plain = json.readTree(json.writeValueAsString(
                new TranscriptController.Result("captions", "zh", List.of(new Cue(1, null, "你好", "nǐ hǎo")))));
        assertThat(plain.has("vocabulary")).isFalse();
        assertThat(plain.path("cues").get(0).has("vi")).isFalse();
        assertThat(plain.path("cues").get(0).has("words")).isFalse();
    }

    @Test
    void decodesGeminiStructuredOutputAndRejectsIncompleteGeneration() throws Exception {
        var response = json.createObjectNode();
        var candidate = response.putArray("candidates").addObject().put("finishReason", "STOP");
        var parts = candidate.putObject("content").putArray("parts");
        parts.addObject().put("thought", true).put("text", "internal");
        var expected = json.createObjectNode();
        expected.putArray("translations").addObject().put("vi", "Chào bạn.").putArray("words").add("你好");
        parts.addObject().put("text", expected.toString());
        var structured = GeminiClient.generatedJson(json, response);
        assertThat(TranscriptTranslator.parseTranslations(structured, 1))
                .containsExactly(new Translation("Chào bạn.", List.of("你好")));
        assertThatThrownBy(() -> GeminiClient.generatedJson(json, json.readTree("""
                {"candidates":[{"finishReason":"MAX_TOKENS"}]}
                """))).isInstanceOf(java.io.IOException.class);
    }

    @Test
    void fallsBackToOriginalChineseAutomaticCaptions() throws Exception {
        when(youtube.metadata(any(), eq(VIDEO), anyLong())).thenReturn(json.readTree("""
                {"duration":900,"subtitles":{"zh":[{"ext":"json3"}]},
                 "automatic_captions":{
                   "zh":[{"ext":"json3","url":"https://example.com/?tlang=zh"}],
                   "zh-Hans-orig":[{"ext":"json3"}]}}
                """));
        when(youtube.captions(any(), eq(VIDEO), eq("zh"), eq(false), anyLong()))
                .thenReturn(json.readTree("{}"));
        when(youtube.captions(any(), eq(VIDEO), eq("zh-Hans-orig"), eq(true), anyLong()))
                .thenReturn(json.readTree("""
                {"events":[{"tStartMs":262000,"segs":[{"utf8":"你好"}]}]}
                """));
        var result = service.transcript(new Request(VIDEO, "zh", 260.0, 335.0));
        assertThat(result.source()).isEqualTo("auto_captions");
        assertThat(result.cues()).containsExactly(new Cue(262.0, null, "你好", "nǐ hǎo"));
        verify(youtube, never()).captions(any(), eq(VIDEO), eq("zh"), eq(true), anyLong());
        verifyNoInteractions(speech);
    }

    @Test
    void limitsSpeechOnlyAndPassesTheSelectedRange() throws Exception {
        when(youtube.metadata(any(), eq(VIDEO), anyLong())).thenReturn(json.readTree("{\"duration\":900}"));
        assertThatThrownBy(() -> service.transcript(new Request(VIDEO, "zh", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(413));
        verifyNoInteractions(speech);

        Path audio = Path.of("sample.mp3");
        when(youtube.audio(any(), eq(VIDEO), eq(260.5), eq(335.0), anyLong())).thenReturn(audio);
        when(speech.transcribe(eq(audio), eq(260.5), eq(335.0), anyLong()))
                .thenReturn(List.of(new Cue(262.5, 264.0, "你好", "nǐ hǎo"))).thenReturn(List.of());
        var request = new Request(VIDEO, "zh", 260.5, 335.0);
        var result = service.transcript(request);
        assertThat(result.source()).isEqualTo("speech");
        assertThat(result.cues()).containsExactly(new Cue(262.5, 264.0, "你好", "nǐ hǎo"));
        assertThatThrownBy(() -> service.transcript(request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(404));
    }

    @Test
    void placesSpeechSegmentsOnTheOriginalTimelineAndHandlesSilence() throws Exception {
        var response = json.readTree("""
                {"text":"你好","segments":[{"start":2.25,"end":3.5,"text":"你好"}]}
                """);
        assertThat(SpeechTranscriber.speechCues(response, 260.5, 335.0))
                .containsExactly(new Cue(262.75, 264.0, "你好", "nǐ hǎo"));
        assertThat(SpeechTranscriber.speechCues(json.readTree("{\"text\":\"\"}"), 0, 40)).isEmpty();
    }

    @Test
    void rejectsIncompleteOrReversedRangesBeforeCallingProviders() {
        for (Request request : List.of(new Request(VIDEO, "zh", null, 335.0),
                new Request(VIDEO, "zh", 335.0, 260.0), new Request(VIDEO, "zh", -1.0, 260.0))) {
            assertThatThrownBy(() -> service.transcript(request))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
        }
        verifyNoInteractions(youtube, speech);
    }
}
