CREATE TABLE listening_lesson_media (
    lesson_id uuid PRIMARY KEY REFERENCES listening_lessons(id) ON DELETE CASCADE,
    mime_type text NOT NULL CHECK (mime_type IN ('audio/mp4', 'audio/mpeg', 'video/mp4')),
    duration_seconds double precision NOT NULL CHECK (duration_seconds > 0 AND duration_seconds < 'Infinity'),
    data bytea NOT NULL CHECK (octet_length(data) BETWEEN 1 AND 24000000)
);
