package com.thanh.workhub.vocabulary;

import java.util.Collection;
import java.util.Map;

/** API công khai của module vocabulary: tra từ trong từ điển HSK đang dùng ({@code app.hsk.syllabus}). */
public interface HskDictionary {

    /**
     * Tra các từ đúng nguyên dạng chữ Hán. Từ có phần tùy chọn như {@code 没（有）} khớp cả {@code 没} và
     * {@code 没有}. Từ có ở nhiều cấp thì lấy cấp thấp nhất. Từ không có trong từ điển thì không có trong map.
     */
    Map<String, Entry> find(Collection<String> words);

    record Entry(int level, int entryNumber, String hanzi, String pinyin, String meaningVi) {
    }
}
