package com.thanh.workhub.lesson.internal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
class LessonProgressStore {
    private final NamedParameterJdbcTemplate jdbc;
    private static final RowMapper<Progress> ROW = (rs, index) -> new Progress(rs.getDouble("position_seconds"),
            List.of((String[]) rs.getArray("completed_sentence_ids").getArray()),
            rs.getObject("updated_at", OffsetDateTime.class));

    LessonProgressStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Progress> find(long userId, UUID lessonId, long revision) {
        return jdbc.query("""
                SELECT position_seconds, completed_sentence_ids, updated_at
                FROM listening_lesson_progress
                WHERE user_id = :userId AND lesson_id = :lessonId AND lesson_revision = :revision
                """, key(userId, lessonId, revision), ROW).stream().findFirst();
    }

    Progress save(long userId, UUID lessonId, long revision, double position, List<String> completed) {
        return jdbc.queryForObject("""
                INSERT INTO listening_lesson_progress AS stored
                    (user_id, lesson_id, lesson_revision, position_seconds, completed_sentence_ids)
                VALUES (:userId, :lessonId, :revision, :position, :completed)
                ON CONFLICT (user_id, lesson_id, lesson_revision) DO UPDATE SET
                    position_seconds = EXCLUDED.position_seconds,
                    completed_sentence_ids = ARRAY(
                        SELECT DISTINCT sentence_id
                        FROM unnest(stored.completed_sentence_ids || EXCLUDED.completed_sentence_ids) AS s(sentence_id)
                        ORDER BY sentence_id
                    ),
                    updated_at = clock_timestamp()
                RETURNING position_seconds, completed_sentence_ids, updated_at
                """, key(userId, lessonId, revision).addValue("position", position)
                .addValue("completed", new SqlArrayValue("text", completed.toArray())), ROW);
    }

    void markCompleted(long userId, UUID lessonId) {
        jdbc.update("""
                INSERT INTO listening_lesson_completions (user_id, lesson_id)
                VALUES (:userId, :lessonId)
                ON CONFLICT DO NOTHING
                """, new MapSqlParameterSource("userId", userId).addValue("lessonId", lessonId));
    }

    private static MapSqlParameterSource key(long userId, UUID lessonId, long revision) {
        return new MapSqlParameterSource("userId", userId).addValue("lessonId", lessonId)
                .addValue("revision", revision);
    }

    record Progress(double position, List<String> completed, OffsetDateTime updatedAt) {}
}
