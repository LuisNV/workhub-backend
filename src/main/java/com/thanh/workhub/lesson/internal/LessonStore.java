package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.lesson.internal.LessonModels.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class LessonStore {
    private static final String SELECT = """
            SELECT id, revision, content, listen_count,
                   (SELECT duration_seconds FROM listening_lesson_media WHERE lesson_id = id) AS media_duration
            FROM listening_lessons
            """;
    private static final String FILTER = """
            WHERE deleted_at IS NULL AND (NOT :liveOnly OR content->>'status' = 'live')
              AND (:status = '' OR content->>'status' = :status)
              AND (:topic = '' OR content->>'topic' = :topic)
              AND (:hsk = 0 OR (content->>'hsk_level')::int = :hsk)
              AND (:query = ''
                   OR strpos(lower(content->>'title'), lower(:query)) > 0
                   OR strpos(lower(content->>'cover_text'), lower(:query)) > 0
                   OR EXISTS (SELECT FROM jsonb_array_elements(content->'sentences') AS s
                              WHERE strpos(lower(s->>'text'), lower(:query)) > 0
                                 OR strpos(lower(s->>'vi'), lower(:query)) > 0))
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final RowMapper<Row> rows = (rs, index) -> new Row(rs.getObject("id", UUID.class),
            rs.getLong("revision"), rs.getLong("listen_count"), decode(rs.getString("content")), rs.getObject("media_duration", Double.class));

    LessonStore(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    long count(MapSqlParameterSource params) {
        return jdbc.queryForObject("SELECT count(*) FROM listening_lessons " + FILTER, params, Long.class);
    }

    List<Row> list(MapSqlParameterSource params) {
        return jdbc.query(SELECT + FILTER + """
                ORDER BY updated_at DESC, id DESC
                LIMIT :size OFFSET :offset
                """, params, rows);
    }

    Optional<Row> find(UUID id, boolean liveOnly) {
        return jdbc.query(SELECT + "WHERE id = :id AND deleted_at IS NULL AND (NOT :liveOnly OR content->>'status' = 'live')",
                new MapSqlParameterSource("id", id).addValue("liveOnly", liveOnly), rows).stream().findFirst();
    }

    Optional<Row> lockPublished(UUID id) {
        return jdbc.query(SELECT + """
                WHERE id = :id AND deleted_at IS NULL AND content->>'status' = 'live'
                FOR SHARE
                """, new MapSqlParameterSource("id", id), rows).stream().findFirst();
    }

    Optional<Long> lockPublishedListenCount(UUID id) {
        return jdbc.query("""
                SELECT listen_count FROM listening_lessons
                WHERE id = :id AND deleted_at IS NULL AND content->>'status' = 'live'
                FOR NO KEY UPDATE
                """, new MapSqlParameterSource("id", id), (rs, row) -> rs.getLong("listen_count"))
                .stream().findFirst();
    }

    boolean recordPlayback(UUID id, long userId, UUID playbackId) {
        return jdbc.update("""
                INSERT INTO listening_lesson_plays (lesson_id, user_id, playback_id)
                VALUES (:id, :userId, :playbackId)
                ON CONFLICT DO NOTHING
                """, new MapSqlParameterSource("id", id).addValue("userId", userId)
                .addValue("playbackId", playbackId)) == 1;
    }

    long incrementListenCount(UUID id) {
        return jdbc.queryForObject("""
                UPDATE listening_lessons SET listen_count = listen_count + 1
                WHERE id = :id RETURNING listen_count
                """, new MapSqlParameterSource("id", id), Long.class);
    }

    Row insert(UUID id, Content content) {
        return jdbc.queryForObject("""
                INSERT INTO listening_lessons(id, revision, content) VALUES (:id, 1, CAST(:content AS jsonb))
                RETURNING id, revision, content, listen_count, NULL::double precision AS media_duration
                """, new MapSqlParameterSource("id", id).addValue("content", encode(content)), rows);
    }

    Optional<Row> update(UUID id, Content content) {
        return jdbc.query("""
                UPDATE listening_lessons
                SET content = CAST(:content AS jsonb), revision = revision + 1, updated_at = clock_timestamp()
                WHERE id = :id AND deleted_at IS NULL AND revision = :revision
                RETURNING id, revision, content, listen_count, NULL::double precision AS media_duration
                """, new MapSqlParameterSource("id", id)
                .addValue("revision", content.revision()).addValue("content", encode(content)), rows).stream().findFirst();
    }

    Optional<DeletionState> lockForDeletion(UUID id) {
        return jdbc.query("""
                SELECT revision, content->>'status' AS status, deleted_at IS NOT NULL AS deleted
                FROM listening_lessons WHERE id = :id FOR UPDATE
                """, new MapSqlParameterSource("id", id),
                (rs, index) -> new DeletionState(rs.getLong("revision"), rs.getString("status"), rs.getBoolean("deleted")))
                .stream().findFirst();
    }

    void setDeleted(UUID id, boolean deleted) {
        jdbc.update("""
                UPDATE listening_lessons
                SET deleted_at = CASE WHEN :deleted THEN clock_timestamp() ELSE NULL END,
                    revision = revision + 1, updated_at = clock_timestamp()
                WHERE id = :id
                """, new MapSqlParameterSource("id", id).addValue("deleted", deleted));
    }

    void saveMedia(UUID id, LessonMedia.Stored media) {
        jdbc.update("""
                INSERT INTO listening_lesson_media(lesson_id, mime_type, duration_seconds, data)
                VALUES (:id, :mime, :duration, :data)
                ON CONFLICT (lesson_id) DO UPDATE SET mime_type = EXCLUDED.mime_type,
                    duration_seconds = EXCLUDED.duration_seconds, data = EXCLUDED.data
                """, new MapSqlParameterSource("id", id).addValue("mime", media.mimeType())
                .addValue("duration", media.duration()).addValue("data", media.data()));
    }

    void removeMedia(UUID id) {
        jdbc.update("DELETE FROM listening_lesson_media WHERE lesson_id = :id", new MapSqlParameterSource("id", id));
    }

    Optional<LessonMedia.Stored> media(UUID id, boolean liveOnly) {
        return jdbc.query("""
                SELECT mime_type, duration_seconds, data
                FROM listening_lesson_media JOIN listening_lessons ON lesson_id = id
                WHERE lesson_id = :id AND deleted_at IS NULL AND (NOT :liveOnly OR content->>'status' = 'live')
                """, new MapSqlParameterSource("id", id).addValue("liveOnly", liveOnly),
                (rs, index) -> new LessonMedia.Stored(rs.getString("mime_type"),
                        rs.getDouble("duration_seconds"), rs.getBytes("data"))).stream().findFirst();
    }

    private Content decode(String content) {
        try {
            return mapper.readValue(content, Content.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid stored listening lesson", e);
        }
    }

    private String encode(Content content) {
        try {
            return mapper.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize listening lesson", e);
        }
    }

    record DeletionState(long revision, String status, boolean deleted) {}

    record Row(UUID id, long revision, long listenCount, Content content, Double mediaDuration) {}
}
