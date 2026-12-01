package com.thanh.workhub.vocabulary.internal.persistence;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.thanh.workhub.vocabulary.HskDictionary;

@Repository
class HskDictionaryQueries implements HskDictionary {
    private final NamedParameterJdbcTemplate jdbc;
    private final String syllabus;

    HskDictionaryQueries(NamedParameterJdbcTemplate jdbc, @Value("${app.hsk.syllabus}") String syllabus) {
        this.jdbc = jdbc;
        this.syllabus = syllabus;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Entry> find(Collection<String> words) {
        Set<String> wanted = words.stream().filter(w -> w != null && !w.isBlank()).collect(
                java.util.stream.Collectors.toSet());
        if (wanted.isEmpty()) return Map.of();
        // Dạng đầy đủ bỏ ngoặc (没有) và dạng rút gọn bỏ cả phần trong ngoặc (没).
        String sql = """
                SELECT level, entry_number, hanzi, pinyin, meaning_vi FROM hsk_vocabulary
                WHERE publish_status = 'live' AND syllabus = :syllabus
                  AND (hanzi = ANY(:words)
                       OR translate(hanzi, '（）()', '') = ANY(:words)
                       OR regexp_replace(hanzi, '[（(][^）)]*[）)]', '', 'g') = ANY(:words))
                ORDER BY level, entry_number
                """;
        var result = new HashMap<String, Entry>();
        jdbc.query(sql, new MapSqlParameterSource("syllabus", syllabus).addValue("words", wanted.toArray(String[]::new)), rs -> {
            var entry = new Entry(rs.getInt("level"), rs.getInt("entry_number"), rs.getString("hanzi"),
                    rs.getString("pinyin"), rs.getString("meaning_vi"));
            for (String form : forms(entry.hanzi())) {
                if (wanted.contains(form)) result.putIfAbsent(form, entry);
            }
        });
        return result;
    }

    static List<String> forms(String hanzi) {
        return List.of(hanzi, hanzi.replaceAll("[（）()]", ""), hanzi.replaceAll("[（(][^）)]*[）)]", ""));
    }
}
