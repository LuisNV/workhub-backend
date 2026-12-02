ALTER TABLE listening_lessons ADD COLUMN deleted_at timestamptz;

DROP INDEX ix_listening_lessons_updated;
DROP INDEX ix_listening_lessons_live;

CREATE INDEX ix_listening_lessons_updated ON listening_lessons (updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;
CREATE INDEX ix_listening_lessons_live ON listening_lessons (updated_at DESC, id DESC)
    WHERE deleted_at IS NULL AND content->>'status' = 'live';
