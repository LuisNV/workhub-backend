package com.thanh.workhub.transcript.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.WordExplainer.Explanation;
import com.thanh.workhub.transcript.internal.WordSuggestController.Context;
import com.thanh.workhub.transcript.internal.WordSuggestController.SuggestRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

class WordSuggestControllerTest {
    private final WordExplainer explainer = mock(WordExplainer.class);
    private final WordSuggestController controller = new WordSuggestController(explainer);

    @Test
    void returnsSuggestionWithContext() throws IOException {
        when(explainer.explainOne(eq("贵"), eq("太贵了。"), eq("Đắt quá."), anyLong())).thenReturn(new Explanation(
                "guì", "đắt, quý", "quý", 2, "Tính từ", List.of(), List.of()));
        var result = controller.suggest(new SuggestRequest(" 贵 ", new Context("太贵了。", "Đắt quá.")));
        assertThat(result.hanzi()).isEqualTo("贵");
        assertThat(result.meaningVi()).isEqualTo("đắt, quý");
        assertThat(result.hskLevel()).isEqualTo(2);
    }

    @Test
    void mapsProviderErrors() throws IOException {
        when(explainer.explainOne(any(), any(), any(), anyLong())).thenThrow(HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS, "quota", null, new byte[0], StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller.suggest(new SuggestRequest("贵", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(429));

        reset(explainer);
        when(explainer.explainOne(any(), any(), any(), anyLong())).thenThrow(new IllegalStateException("no key"));
        assertThatThrownBy(() -> controller.suggest(new SuggestRequest("贵", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(503));
    }

    @Test
    void explainOneSendsContextAndParsesSingleWord() throws IOException {
        var mapper = new ObjectMapper();
        var llm = mock(GeminiClient.class);
        when(llm.configured()).thenReturn(true);
        when(llm.generate(any(), any(), any(), any(), anyLong(), any())).thenReturn(mapper.readTree("""
                {"items":[{"hanzi":"贵","pinyin":"guì","meaningVi":"đắt","hanViet":"quý","hskLevel":2,
                "wordType":"Tính từ","decomposition":[{"character":"贵","hanViet":"quý","layoutVi":"Trên – dưới",
                "mnemonicVi":"Tiền ở giữa → đắt","components":[{"character":"贝","hanViet":"bối","meaningVi":"tiền"}]}],
                "examples":[{"sentenceZh":"很贵。","pinyin":"hěn guì.","translationVi":"Rất đắt."}]}]}
                """));
        var explainer = new WordExplainer(mapper, llm, "m");
        var result = explainer.explainOne("贵", "太贵了。", null, System.nanoTime() + 1_000_000_000L);
        assertThat(result.decomposition()).hasSize(1);
        assertThat(result.examples()).hasSize(1);
        verify(llm).generate(eq("m"), contains("context"), eq("{\"words\":[\"贵\"],\"context\":{\"zh\":\"太贵了。\"}}"), any(), anyLong(), any());
    }
}
