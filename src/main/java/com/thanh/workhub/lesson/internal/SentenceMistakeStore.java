package com.thanh.workhub.lesson.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Câu nghe chép điểm thấp ({@code user_sentence_mistakes}) cho Sổ lỗi ở tab Ôn tập. */
@Repository
class SentenceMistakeStore {
    private final NamedParameterJdbcTemplate jdbc;

    SentenceMistakeStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void save(long userId, UUID lessonId, String sentenceId, int score, List<Integer> wrongIndexes, Instant at) {
        jdbc.update("""
                INSERT INTO user_sentence_mistakes (user_id, lesson_id, sentence_id, score, wrong_indexes, updated_at)
                VALUES (:userId, :lessonId, :sentenceId, :score, :wrongIndexes, :at)
                ON CONFLICT (user_id, lesson_id, sentence_id) DO UPDATE
                SET score = EXCLUDED.score, wrong_indexes = EXCLUDED.wrong_indexes, updated_at = EXCLUDED.updated_at
                """, params(userId, lessonId, sentenceId)
                .addValue("score", score)
                .addValue("wrongIndexes", wrongIndexes.toArray(Integer[]::new))
                .addValue("at", Timestamp.from(at)));
    }

    void delete(long userId, UUID lessonId, String sentenceId) {
        jdbc.update("""
                DELETE FROM user_sentence_mistakes
                WHERE user_id = :userId AND lesson_id = :lessonId AND sentence_id = :sentenceId
                """, params(userId, lessonId, sentenceId));
    }

    private static MapSqlParameterSource params(long userId, UUID lessonId, String sentenceId) {
        return new MapSqlParameterSource("userId", userId).addValue("lessonId", lessonId)
                .addValue("sentenceId", sentenceId);
    }
}
