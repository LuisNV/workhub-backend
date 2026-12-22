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
        var counts = jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM user_vocabulary_progress
                        WHERE user_id = :userId AND syllabus = :syllabus) AS learned_words,
                       (SELECT count(*) FROM listening_lesson_completions
                        WHERE user_id = :userId) AS completed_lessons
                """, Map.of("userId", userId, "syllabus", syllabus));
        return new Stats(activity.streakDays(userId), ((Number) counts.get("learned_words")).longValue(),
                ((Number) counts.get("completed_lessons")).longValue());
    }

    record Stats(long streakDays, long learnedWords, long completedLessons) {}
}
