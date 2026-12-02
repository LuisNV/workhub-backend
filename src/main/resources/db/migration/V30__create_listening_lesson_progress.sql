CREATE TABLE listening_lesson_progress (
    user_id bigint NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    lesson_id uuid NOT NULL REFERENCES listening_lessons(id) ON DELETE CASCADE,
    lesson_revision bigint NOT NULL CHECK (lesson_revision > 0),
    position_seconds double precision NOT NULL CHECK (position_seconds >= 0 AND position_seconds < 'Infinity'),
    completed_sentence_ids text[] NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (user_id, lesson_id, lesson_revision)
);

CREATE INDEX ix_listening_lesson_progress_lesson ON listening_lesson_progress (lesson_id);
