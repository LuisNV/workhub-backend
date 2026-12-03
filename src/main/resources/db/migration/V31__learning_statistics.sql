CREATE TABLE user_learning_days (
    user_id bigint NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    study_date date NOT NULL,
    PRIMARY KEY (user_id, study_date)
);

CREATE TABLE listening_lesson_completions (
    user_id bigint NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    lesson_id uuid NOT NULL REFERENCES listening_lessons(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, lesson_id)
);

CREATE INDEX ix_listening_lesson_completions_lesson ON listening_lesson_completions (lesson_id);

CREATE TABLE listening_lesson_plays (
    lesson_id uuid NOT NULL REFERENCES listening_lessons(id) ON DELETE CASCADE,
    user_id bigint NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    playback_id uuid NOT NULL,
    PRIMARY KEY (lesson_id, user_id, playback_id)
);

CREATE INDEX ix_listening_lesson_plays_user ON listening_lesson_plays (user_id);

-- Khôi phục ngày gần nhất còn lưu cho từng từ và phiên bản bài nghe.
INSERT INTO user_learning_days (user_id, study_date)
SELECT user_id, (last_reviewed_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
FROM user_vocabulary_progress
UNION
SELECT user_id, (updated_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
FROM listening_lesson_progress
WHERE position_seconds > 0 OR cardinality(completed_sentence_ids) > 0;

INSERT INTO listening_lesson_completions (user_id, lesson_id)
SELECT p.user_id, p.lesson_id
FROM listening_lesson_progress p
JOIN listening_lessons l ON l.id = p.lesson_id AND l.revision = p.lesson_revision
WHERE jsonb_array_length(l.content->'sentences') > 0
  AND NOT EXISTS (
      SELECT 1 FROM jsonb_array_elements(l.content->'sentences') AS sentence(value)
      WHERE NOT (sentence.value->>'id' = ANY(p.completed_sentence_ids))
  );
