package com.thanh.workhub.vocabulary.internal.persistence;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.thanh.workhub.vocabulary.internal.persistence.HskProgressRepository.WordKey;

/** Sổ lỗi từ vựng ({@code user_word_mistakes}). Gọi trong transaction của lượt ôn. */
@Repository
public class HskMistakeRepository {
    /** Đúng liên tiếp bấy nhiêu lần thì từ rời sổ lỗi. */
    public static final int CLEAR_AFTER_CORRECT = 3;

    private final NamedParameterJdbcTemplate jdbc;

    public HskMistakeRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void recordWrong(long userId, String syllabus, WordKey word, String answer, Instant at) {
        jdbc.update("""
                INSERT INTO user_word_mistakes AS m
                    (user_id, syllabus, level, entry_number, wrong_count, correct_in_row, confused_with, last_wrong_at)
                VALUES (:userId, :syllabus, :level, :entryNumber, 1, 0, :answer, :at)
                ON CONFLICT (user_id, syllabus, level, entry_number) DO UPDATE
                SET wrong_count = m.wrong_count + 1,
                    correct_in_row = 0,
                    confused_with = COALESCE(EXCLUDED.confused_with, m.confused_with),
                    last_wrong_at = EXCLUDED.last_wrong_at
                """, params(userId, syllabus, word)
                .addValue("answer", blankToNull(answer))
                .addValue("at", Timestamp.from(at)));
    }

    /** Đúng một lần: tăng chuỗi đúng; đủ {@link #CLEAR_AFTER_CORRECT} lần thì xoá khỏi sổ. */
    public void recordCorrect(long userId, String syllabus, WordKey word) {
        var params = params(userId, syllabus, word).addValue("clearAfter", CLEAR_AFTER_CORRECT);
        jdbc.update("""
                UPDATE user_word_mistakes SET correct_in_row = correct_in_row + 1
                WHERE user_id = :userId AND syllabus = :syllabus AND level = :level AND entry_number = :entryNumber
                """, params);
        jdbc.update("""
                DELETE FROM user_word_mistakes
                WHERE user_id = :userId AND syllabus = :syllabus AND level = :level AND entry_number = :entryNumber
                  AND correct_in_row >= :clearAfter
                """, params);
    }

    private static MapSqlParameterSource params(long userId, String syllabus, WordKey word) {
        return new MapSqlParameterSource("userId", userId).addValue("syllabus", syllabus)
                .addValue("level", word.level()).addValue("entryNumber", word.entryNumber());
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
