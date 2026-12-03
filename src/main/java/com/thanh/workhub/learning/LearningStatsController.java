package com.thanh.workhub.learning;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.thanh.workhub.platform.security.CurrentUserId;

@RestController
class LearningStatsController {
    private final NamedParameterJdbcTemplate jdbc;
    private final LearningActivity activity;
    private final String syllabus;

    LearningStatsController(NamedParameterJdbcTemplate jdbc, LearningActivity activity,
            @Value("${app.hsk.syllabus}") String syllabus) {
        this.jdbc = jdbc;
        this.activity = activity;
        this.syllabus = syllabus;
    }

    @GetMapping("/api/v1/users/me/learning-stats")
    Stats get(@CurrentUserId Long userId) {
        var today = activity.today();
        return jdbc.queryForObject("""
                WITH RECURSIVE streak(study_date) AS (
                    SELECT max(study_date)
                    FROM user_learning_days
                    WHERE user_id = :userId AND study_date BETWEEN :yesterday AND :today
                    UNION ALL
                    SELECT d.study_date
                    FROM user_learning_days d
                    JOIN streak s ON d.study_date = s.study_date - 1
                    WHERE d.user_id = :userId
                )
                SELECT (SELECT count(study_date) FROM streak) AS streak_days,
                       (SELECT count(*) FROM user_vocabulary_progress
                        WHERE user_id = :userId AND syllabus = :syllabus) AS learned_words,
                       (SELECT count(*) FROM listening_lesson_completions
                        WHERE user_id = :userId) AS completed_lessons
                """, Map.of("userId", userId, "syllabus", syllabus, "today", today,
                        "yesterday", today.minusDays(1)),
                (rs, row) -> new Stats(rs.getLong("streak_days"), rs.getLong("learned_words"),
                        rs.getLong("completed_lessons")));
    }

    record Stats(long streakDays, long learnedWords, long completedLessons) {}
}
