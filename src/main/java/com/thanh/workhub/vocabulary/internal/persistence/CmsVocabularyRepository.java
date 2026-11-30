package com.thanh.workhub.vocabulary.internal.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabRequest;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabResponse;

@Repository
public class CmsVocabularyRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public CmsVocabularyRepository(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** Serialize CMS writes, including duplicate checks and allocation of mobile keys. */
    public void lockWrites() {
        jdbc.query("SELECT pg_advisory_xact_lock(1129141078)", new MapSqlParameterSource(), rs -> null);
    }

    private MapSqlParameterSource key(String syllabus, UUID id) {
        return new MapSqlParameterSource("syllabus", syllabus).addValue("id", id);
    }

    public Optional<CmsVocabResponse> find(String syllabus, UUID id) {
        return jdbc.query("SELECT * FROM hsk_vocabulary WHERE syllabus = :syllabus AND cms_id = :id",
                key(syllabus, id), this::read).stream().findFirst();
    }

    private static final String FILTER = """
            FROM hsk_vocabulary WHERE syllabus = :syllabus
              AND (:level IS NULL OR level = :level)
              AND (:status IS NULL OR publish_status = :status)
              AND (strpos(lower(hanzi), :query) > 0 OR strpos(lower(pinyin), :query) > 0
                   OR strpos(lower(meaning_vi), :query) > 0)
            """;

    private MapSqlParameterSource filter(String syllabus, Integer level, String status, String query) {
        return new MapSqlParameterSource("syllabus", syllabus)
                .addValue("level", level, java.sql.Types.INTEGER)
                .addValue("status", status, java.sql.Types.VARCHAR).addValue("query", query);
    }

    public long count(String syllabus, Integer level, String status, String query) {
        return jdbc.queryForObject("SELECT count(*) " + FILTER, filter(syllabus, level, status, query), Long.class);
    }

    public List<CmsVocabResponse> list(String syllabus, Integer level, String status, String query,
            long offset, int size) {
        return jdbc.query("SELECT * " + FILTER + """
                ORDER BY level, display_order NULLS LAST, entry_number
                LIMIT :size OFFSET :offset
                """, filter(syllabus, level, status, query).addValue("size", size).addValue("offset", offset), this::read);
    }

    public boolean duplicate(String syllabus, UUID id, String hanzi) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM hsk_vocabulary
                    WHERE syllabus = :syllabus AND cms_id <> :id AND hanzi = :hanzi)
                """, key(syllabus, id).addValue("hanzi", hanzi), Boolean.class));
    }

    public void save(String syllabus, UUID id, CmsVocabRequest value, boolean create) {
        var p = key(syllabus, id).addValue("hanzi", value.hanzi().strip())
                .addValue("pinyin", value.pinyin().strip()).addValue("meaning", value.meaningVi().strip())
                .addValue("pos", value.partOfSpeech()).addValue("note", value.shortNote())
                .addValue("level", value.hskLevel()).addValue("order", value.orderInLevel())
                .addValue("status", value.status()).addValue("audio", value.audioUrl().strip())
                .addValue("hvMeaning", value.hanVietMeaning())
                .addValue("characters", json(value.characters()));
        if (create) {
            jdbc.update("""
                    INSERT INTO hsk_vocabulary (syllabus, level, entry_number, cms_id, hanzi, pinyin, meaning_vi)
                    SELECT :syllabus, :level, coalesce(max(entry_number), 0) + 1, :id, :hanzi, :pinyin, :meaning
                    FROM hsk_vocabulary WHERE syllabus = :syllabus AND level = :level
                    """, p);
        }
        jdbc.update("""
                UPDATE hsk_vocabulary SET hanzi = :hanzi, pinyin = :pinyin, meaning_vi = :meaning,
                    word_type_vi = :pos, usage_note_vi = :note, display_order = :order,
                    publish_status = :status, audio_path = :audio, han_viet_note_vi = :hvMeaning,
                    characters = CAST(:characters AS jsonb), revision = revision + 1,
                    practice_syllable = CASE WHEN hanzi <> :hanzi OR pinyin <> :pinyin OR audio_path IS DISTINCT FROM :audio
                        THEN NULL ELSE practice_syllable END,
                    practice_position = CASE WHEN hanzi <> :hanzi OR pinyin <> :pinyin OR audio_path IS DISTINCT FROM :audio
                        THEN NULL ELSE practice_position END,
                    practice_tone = CASE WHEN hanzi <> :hanzi OR pinyin <> :pinyin OR audio_path IS DISTINCT FROM :audio
                        THEN NULL ELSE practice_tone END
                WHERE syllabus = :syllabus AND cms_id = :id
                """, p);
        jdbc.update("""
                DELETE FROM hsk_vocabulary_examples e USING hsk_vocabulary v
                WHERE v.syllabus = :syllabus AND v.cms_id = :id AND e.syllabus = v.syllabus
                    AND e.level = v.level AND e.entry_number = v.entry_number
                """, p);
        int position = 0;
        for (var example : value.examples()) {
            p.addValue("position", ++position).addValue("zh", example.hanzi()).addValue("py", example.pinyin())
                    .addValue("vi", example.meaningVi()).addValue("exampleNote", example.note());
            jdbc.update("""
                    INSERT INTO hsk_vocabulary_examples
                        (syllabus, level, entry_number, position, sentence_zh, pinyin, translation_vi, note_vi)
                    SELECT syllabus, level, entry_number, :position, :zh, :py, :vi, :exampleNote
                    FROM hsk_vocabulary WHERE syllabus = :syllabus AND cms_id = :id
                    """, p);
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode characters", e); }
    }

    private CmsVocabResponse read(ResultSet rs, int row) throws SQLException {
        var p = new MapSqlParameterSource("syllabus", rs.getString("syllabus"))
                .addValue("level", rs.getInt("level")).addValue("entry", rs.getInt("entry_number"));
        var examples = jdbc.query("""
                SELECT * FROM hsk_vocabulary_examples WHERE syllabus = :syllabus
                    AND level = :level AND entry_number = :entry ORDER BY position
                """, p, (e, n) -> new CmsVocabRequest.Example(e.getString("sentence_zh"), e.getString("pinyin"),
                        e.getString("translation_vi"), text(e, "note_vi")));
        try {
            return new CmsVocabResponse(rs.getObject("cms_id", UUID.class), rs.getString("hanzi"),
                    rs.getString("pinyin"), rs.getString("meaning_vi"), text(rs, "word_type_vi"),
                    text(rs, "usage_note_vi"), rs.getInt("level"), (Integer) rs.getObject("display_order"),
                    rs.getString("publish_status"), text(rs, "audio_path"), text(rs, "han_viet_note_vi"),
                    mapper.readValue(rs.getString("characters"), new TypeReference<List<CmsVocabRequest.CharacterInfo>>() {}),
                    examples, rs.getLong("revision"));
        } catch (JsonProcessingException e) { throw new SQLException("Invalid stored characters", e); }
    }

    private static String text(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? "" : value;
    }
}
