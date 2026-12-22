package com.thanh.workhub.learning;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class LearningActivity {
    private static final ZoneId STUDY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public LearningActivity(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void record(long userId, Instant at) {
        jdbc.update("""
                INSERT INTO user_learning_days (user_id, study_date)
                VALUES (:userId, :date)
                ON CONFLICT DO NOTHING
                """, Map.of("userId", userId, "date", studyDate(at)));
    }

    public void record(long userId) {
        record(userId, clock.instant());
    }

    public LocalDate today() {
        return studyDate(clock.instant());
    }

    public static ZoneId zone() {
        return STUDY_ZONE;
    }

    /** Số ngày học liên tiếp tính đến hôm nay (hôm nay chưa học thì tính đến hôm qua). */
    public long streakDays(long userId) {
        var today = today();
        Long streak = jdbc.queryForObject("""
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
                SELECT count(study_date) FROM streak
                """, Map.of("userId", userId, "today", today, "yesterday", today.minusDays(1)), Long.class);
        return streak == null ? 0 : streak;
    }

    /** Các ngày có học trong khoảng [from, to]. */
    public Set<LocalDate> studiedDays(long userId, LocalDate from, LocalDate to) {
        List<LocalDate> days = jdbc.queryForList("""
                SELECT study_date FROM user_learning_days
                WHERE user_id = :userId AND study_date BETWEEN :from AND :to
                """, Map.of("userId", userId, "from", from, "to", to), LocalDate.class);
        return new HashSet<>(days);
    }

    private static LocalDate studyDate(Instant instant) {
        return instant.atZone(STUDY_ZONE).toLocalDate();
    }
}
