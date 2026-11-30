CREATE TABLE listening_lessons (
    id uuid PRIMARY KEY,
    revision bigint NOT NULL CHECK (revision > 0),
    content jsonb NOT NULL,
    listen_count bigint NOT NULL DEFAULT 0 CHECK (listen_count >= 0),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX ix_listening_lessons_updated ON listening_lessons (updated_at DESC, id DESC);
CREATE INDEX ix_listening_lessons_live ON listening_lessons (updated_at DESC, id DESC)
    WHERE content->>'status' = 'live';
