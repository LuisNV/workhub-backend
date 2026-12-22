package com.thanh.workhub.review;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.thanh.workhub.learning.LearningActivity;
import com.thanh.workhub.platform.security.CurrentUserId;

/**
 * Tab Ôn tập: việc cần ôn hôm nay (từ đến hạn theo lịch lặp lại ngắt quãng, câu nghe chép điểm thấp),
 * chuỗi ngày học trong tuần, dự báo 7 ngày tới và Sổ lỗi.
 */
@RestController
@RequestMapping("/api/v1/review")
class ReviewController {
    /** Ước lượng thời gian: mỗi thẻ ~15 giây, mỗi câu chép lại ~40 giây. */
    private static final int SECONDS_PER_WORD = 15;
    private static final int SECONDS_PER_SENTENCE = 40;
    private static final int FREQUENT_MISTAKES = 3;
    private static final int MAX_LIST = 200;

    private final NamedParameterJdbcTemplate jdbc;
    private final LearningActivity activity;
    private final String syllabus;

    ReviewController(NamedParameterJdbcTemplate jdbc, LearningActivity activity,
            @Value("${app.hsk.syllabus}") String syllabus) {
        this.jdbc = jdbc;
        this.activity = activity;
        this.syllabus = syllabus;
    }

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    Summary summary(@CurrentUserId Long userId) {
        var zone = LearningActivity.zone();
        LocalDate today = activity.today();
        Instant endOfToday = today.plusDays(1).atStartOfDay(zone).toInstant();
        Instant startOfToday = today.atStartOfDay(zone).toInstant();
        var params = params(userId)
                .addValue("endOfToday", OffsetDateTime.ofInstant(endOfToday, ZoneOffset.UTC))
                .addValue("startOfToday", OffsetDateTime.ofInstant(startOfToday, ZoneOffset.UTC))
                .addValue("zone", zone.getId());

        // Từ đến hạn hôm nay (kể cả quá hạn), và cấp có nhiều từ đến hạn nhất để mở thẻ ghi nhớ.
        var due = jdbc.queryForList("""
                SELECT level, count(*) AS n FROM user_vocabulary_progress
                WHERE user_id = :userId AND syllabus = :syllabus AND due_at < :endOfToday
                GROUP BY level ORDER BY count(*) DESC, level
                """, params);
        long dueWords = due.stream().mapToLong(row -> ((Number) row.get("n")).longValue()).sum();
        Integer dueLevel = due.isEmpty() ? null : ((Number) due.get(0).get("level")).intValue();

        long weakSentences = count("""
                SELECT count(*) FROM user_sentence_mistakes m
                JOIN listening_lessons l ON l.id = m.lesson_id
                WHERE m.user_id = :userId AND l.deleted_at IS NULL AND l.content->>'status' = 'live'
                """, params);
        long wordMistakes = count("""
                SELECT count(*) FROM user_word_mistakes WHERE user_id = :userId AND syllabus = :syllabus
                """, params);
        long reviewedToday = count("""
                SELECT count(*) FROM user_vocabulary_progress
                WHERE user_id = :userId AND syllabus = :syllabus AND last_reviewed_at >= :startOfToday
                """, params);

        // Dự báo 7 ngày tới (bắt đầu từ ngày mai), theo ngày giờ Việt Nam.
        Map<LocalDate, Long> perDay = new HashMap<>();
        jdbc.query("""
                SELECT (due_at AT TIME ZONE :zone)::date AS day, count(*) AS n
                FROM user_vocabulary_progress
                WHERE user_id = :userId AND syllabus = :syllabus
                  AND due_at >= :endOfToday AND due_at < :endOfToday + interval '7 days'
                GROUP BY 1
                """, params, rs -> {
            perDay.put(rs.getObject("day", LocalDate.class), rs.getLong("n"));
        });
        var forecast = new ArrayList<DayCount>(7);
        for (int i = 1; i <= 7; i++) {
            LocalDate day = today.plusDays(i);
            forecast.add(new DayCount(day, perDay.getOrDefault(day, 0L)));
        }

        // Tuần hiện tại (thứ Hai → Chủ nhật).
        LocalDate monday = today.with(DayOfWeek.MONDAY);
        var studied = activity.studiedDays(userId, monday, monday.plusDays(6));
        var week = new ArrayList<WeekDay>(7);
        for (int i = 0; i < 7; i++) {
            LocalDate day = monday.plusDays(i);
            week.add(new WeekDay(day, studied.contains(day), day.equals(today)));
        }

        long seconds = dueWords * SECONDS_PER_WORD + weakSentences * SECONDS_PER_SENTENCE;
        int minutes = seconds == 0 ? 0 : (int) Math.max(1, Math.round(seconds / 60.0));
        return new Summary(dueWords, dueLevel, weakSentences, wordMistakes, minutes, reviewedToday,
                activity.streakDays(userId), week, forecast, words(userId, FREQUENT_MISTAKES));
    }

    @GetMapping("/mistakes/words")
    @Transactional(readOnly = true)
    List<WordMistake> wordMistakes(@CurrentUserId Long userId) {
        return words(userId, MAX_LIST);
    }

    @GetMapping("/mistakes/sentences")
    @Transactional(readOnly = true)
    List<SentenceMistake> sentenceMistakes(@CurrentUserId Long userId) {
        return jdbc.query("""
                SELECT m.lesson_id, l.content->>'title' AS title, (l.content->>'cover_gradient')::int AS cover_gradient,
                       (l.content->>'hsk_level')::int AS hsk_level, s.idx, s.value->>'id' AS sentence_id,
                       s.value->>'text' AS text, s.value->>'pinyin' AS pinyin, s.value->>'vi' AS vi,
                       m.score, m.wrong_indexes, m.updated_at
                FROM user_sentence_mistakes m
                JOIN listening_lessons l ON l.id = m.lesson_id
                CROSS JOIN LATERAL jsonb_array_elements(l.content->'sentences') WITH ORDINALITY AS s(value, idx)
                WHERE m.user_id = :userId AND l.deleted_at IS NULL AND l.content->>'status' = 'live'
                  AND s.value->>'id' = m.sentence_id
                ORDER BY m.updated_at DESC
                LIMIT :limit
                """, params(userId).addValue("limit", MAX_LIST), (rs, row) -> {
            Integer[] wrong = (Integer[]) rs.getArray("wrong_indexes").getArray();
            return new SentenceMistake(rs.getObject("lesson_id", UUID.class), rs.getString("title"),
                    rs.getInt("cover_gradient"), rs.getInt("hsk_level"), rs.getString("sentence_id"),
                    rs.getInt("idx"), rs.getString("text"), rs.getString("pinyin"), rs.getString("vi"),
                    rs.getInt("score"), Arrays.asList(wrong), rs.getObject("updated_at", OffsetDateTime.class));
        });
    }

    private List<WordMistake> words(long userId, int limit) {
        return jdbc.query("""
                SELECT m.level, m.entry_number, v.hanzi, v.pinyin, v.meaning_vi, v.audio_path,
                       m.wrong_count, m.confused_with, m.last_wrong_at
                FROM user_word_mistakes m
                JOIN hsk_vocabulary v ON v.syllabus = m.syllabus AND v.level = m.level
                                     AND v.entry_number = m.entry_number
                WHERE m.user_id = :userId AND m.syllabus = :syllabus AND v.publish_status = 'live'
                ORDER BY m.wrong_count DESC, m.last_wrong_at DESC
                LIMIT :limit
                """, params(userId).addValue("limit", limit), (rs, row) -> new WordMistake(
                rs.getInt("level"), rs.getInt("entry_number"), rs.getString("hanzi"), rs.getString("pinyin"),
                rs.getString("meaning_vi"), rs.getString("audio_path"), rs.getInt("wrong_count"),
                rs.getString("confused_with"), rs.getObject("last_wrong_at", OffsetDateTime.class)));
    }

    private long count(String sql, MapSqlParameterSource params) {
        Long value = jdbc.queryForObject(sql, params, Long.class);
        return value == null ? 0 : value;
    }

    private MapSqlParameterSource params(long userId) {
        return new MapSqlParameterSource("userId", userId).addValue("syllabus", syllabus);
    }

    record Summary(long dueWords, Integer dueLevel, long weakSentences, long wordMistakes, int estimatedMinutes,
                   long reviewedToday, long streakDays, List<WeekDay> week, List<DayCount> forecast,
                   List<WordMistake> frequentMistakes) {}

    record WeekDay(LocalDate date, boolean studied, boolean today) {}

    record DayCount(LocalDate date, long count) {}

    record WordMistake(int level, int entryNumber, String hanzi, String pinyin, String meaning, String audioPath,
                       int wrongCount, String confusedWith, OffsetDateTime lastWrongAt) {}

    record SentenceMistake(UUID lessonId, String lessonTitle, int coverGradient, int hskLevel, String sentenceId,
                           int sentenceIndex, String text, String pinyin, String vi, int score,
                           List<Integer> wrongIndexes, OffsetDateTime updatedAt) {}
}
