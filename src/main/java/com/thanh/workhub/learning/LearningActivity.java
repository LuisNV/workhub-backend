package com.thanh.workhub.learning;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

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

    LocalDate today() {
        return studyDate(clock.instant());
    }

    private static LocalDate studyDate(Instant instant) {
        return instant.atZone(STUDY_ZONE).toLocalDate();
    }
}
