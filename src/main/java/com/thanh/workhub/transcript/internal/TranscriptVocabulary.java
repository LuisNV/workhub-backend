package com.thanh.workhub.transcript.internal;

import com.ibm.icu.text.BreakIterator;
import com.ibm.icu.util.ULocale;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import com.thanh.workhub.transcript.internal.TranscriptController.HskWord;
import com.thanh.workhub.transcript.internal.TranscriptController.Result;
import com.thanh.workhub.transcript.internal.TranscriptController.VocabularyItem;
import com.thanh.workhub.transcript.internal.TranscriptController.Word;
import com.thanh.workhub.transcript.internal.TranscriptTranslator.Translation;
import com.thanh.workhub.vocabulary.HskDictionary;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Gắn bản dịch và danh sách từ vào từng câu, đối chiếu từng từ với từ điển HSK, rồi nhờ AI giải thích
 * các từ chưa có trong từ điển ({@code vocabulary}).
 *
 * <p>Ưu tiên cách tách từ của AI. Nếu AI không trả hoặc trả sai (đổi chữ, thiếu chữ Hán), dùng ICU
 * rồi gộp các mảnh liền nhau khi ghép lại thành một từ HSK (ví dụ 图书 + 馆 → 图书馆).
 */
@Component
class TranscriptVocabulary {
    private static final int MAX_MERGE = 3;

    private final HskDictionary dictionary;
    private final WordExplainer explainer;

    TranscriptVocabulary(HskDictionary dictionary, WordExplainer explainer) {
        this.dictionary = dictionary;
        this.explainer = explainer;
    }

    Result annotate(Result result, List<Translation> translations, long deadline) {
        List<Cue> cues = result.cues();
        List<List<String>> segments = new ArrayList<>(cues.size());
        boolean[] fromAi = new boolean[cues.size()];
        Set<String> candidates = new HashSet<>();
        for (int i = 0; i < cues.size(); i++) {
            String text = cues.get(i).text();
            List<String> words = valid(text, translations.get(i).words()) ? translations.get(i).words() : null;
            fromAi[i] = words != null;
            List<String> tokens = fromAi[i] ? words : icuTokens(text);
            segments.add(tokens);
            candidates.addAll(tokens);
            if (words == null) candidates.addAll(joins(tokens));
        }
        Map<String, HskDictionary.Entry> found = dictionary.find(candidates);

        Map<String, Integer> unknown = new LinkedHashMap<>();
        List<Cue> annotated = new ArrayList<>(cues.size());
        for (int i = 0; i < cues.size(); i++) {
            List<String> tokens = fromAi[i] ? segments.get(i) : merge(segments.get(i), found);
            List<Word> words = new ArrayList<>(tokens.size());
            for (String token : tokens) {
                HskDictionary.Entry entry = found.get(token);
                if (entry == null) unknown.merge(token, 1, Integer::sum);
                words.add(new Word(token, TranscriptService.pinyin(token), entry == null ? null
                        : new HskWord(entry.level(), entry.entryNumber(), entry.hanzi(), entry.pinyin(),
                                entry.meaningVi())));
            }
            annotated.add(cues.get(i).withTranslation(translations.get(i).vi(), words));
        }
        // Từ xuất hiện nhiều trước; cùng số lần thì giữ thứ tự xuất hiện đầu tiên (sort ổn định).
        List<String> ordered = unknown.keySet().stream()
                .sorted(Comparator.comparingInt((String w) -> unknown.get(w)).reversed()).toList();
        // If translation returned only fallback rows, keep the local vocabulary without another Gemini call.
        Map<String, WordExplainer.Explanation> explained = translations.stream().anyMatch(t -> !t.vi().isEmpty())
                ? explainer.explain(ordered, deadline)
                : Map.of();
        List<VocabularyItem> vocabulary = ordered.stream().map(word -> {
            var e = explained.get(word);
            return e == null
                    ? new VocabularyItem(word, TranscriptService.pinyin(word), unknown.get(word),
                            null, null, null, null, null, null)
                    : new VocabularyItem(word, e.pinyin() != null ? e.pinyin() : TranscriptService.pinyin(word),
                            unknown.get(word), e.meaningVi(), e.hanViet(), e.hskLevel(), e.wordType(),
                            e.decomposition(), e.examples());
        }).toList();
        return new Result(result.source(), result.language(), annotated, vocabulary);
    }

    /** Các từ phải lần lượt khớp nguyên văn trong câu và phủ hết mọi chữ Hán của câu. */
    static boolean valid(String text, List<String> words) {
        if (words == null || words.isEmpty()) return false;
        int cursor = 0;
        for (String word : words) {
            if (!hasHan(word)) return false;
            int at = text.indexOf(word, cursor);
            if (at < 0 || hasHan(text.substring(cursor, at))) return false;
            cursor = at + word.length();
        }
        return !hasHan(text.substring(cursor));
    }

    static List<String> icuTokens(String text) {
        BreakIterator words = BreakIterator.getWordInstance(ULocale.CHINESE);
        words.setText(text);
        List<String> tokens = new ArrayList<>();
        for (int start = words.first(), end = words.next(); end != BreakIterator.DONE; start = end, end = words.next()) {
            String token = text.substring(start, end);
            if (hasHan(token)) tokens.add(token);
        }
        return tokens;
    }

    /** Ghép 2..3 mảnh ICU liền nhau để tra xem có phải một từ HSK không. */
    private static List<String> joins(List<String> tokens) {
        List<String> joined = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            StringBuilder word = new StringBuilder(tokens.get(i));
            for (int n = 1; n < MAX_MERGE && i + n < tokens.size(); n++) joined.add(word.append(tokens.get(i + n)).toString());
        }
        return joined;
    }

    /** Ghép tham lam dài nhất trước: chỉ gộp khi chuỗi ghép là từ HSK. */
    static List<String> merge(List<String> tokens, Map<String, ?> dictionary) {
        List<String> merged = new ArrayList<>(tokens.size());
        for (int i = 0; i < tokens.size(); ) {
            int take = 1;
            for (int n = Math.min(MAX_MERGE, tokens.size() - i); n > 1; n--) {
                if (dictionary.containsKey(String.join("", tokens.subList(i, i + n)))) {
                    take = n;
                    break;
                }
            }
            merged.add(String.join("", tokens.subList(i, i + take)));
            i += take;
        }
        return merged;
    }

    private static boolean hasHan(String text) {
        return text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
    }
}
