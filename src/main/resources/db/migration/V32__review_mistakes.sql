-- Sổ lỗi cho tab Ôn tập.

-- Từ trả lời sai (thẻ ghi nhớ, kiểm tra). Đúng 3 lần liên tiếp thì rời sổ.
CREATE TABLE user_word_mistakes (
    user_id        bigint      NOT NULL REFERENCES app_users (id) ON DELETE CASCADE,
    syllabus       varchar(16) NOT NULL,
    level          smallint    NOT NULL,
    entry_number   integer     NOT NULL,
    wrong_count    integer     NOT NULL CHECK (wrong_count > 0),
    correct_in_row smallint    NOT NULL DEFAULT 0 CHECK (correct_in_row >= 0),
    confused_with  varchar(64),
    last_wrong_at  timestamptz NOT NULL,
    PRIMARY KEY (user_id, syllabus, level, entry_number),
    FOREIGN KEY (syllabus, level, entry_number) REFERENCES hsk_vocabulary ON DELETE CASCADE
);

CREATE INDEX ix_user_word_mistakes_rank ON user_word_mistakes (user_id, wrong_count DESC, last_wrong_at DESC);

-- Câu nghe chép dưới 80% (hoặc phải xem đáp án). Chép lại đạt từ 80% thì rời sổ.
CREATE TABLE user_sentence_mistakes (
    user_id       bigint       NOT NULL REFERENCES app_users (id) ON DELETE CASCADE,
    lesson_id     uuid         NOT NULL REFERENCES listening_lessons (id) ON DELETE CASCADE,
    sentence_id   varchar(100) NOT NULL,
    score         smallint     NOT NULL CHECK (score BETWEEN 0 AND 100),
    wrong_indexes integer[]    NOT NULL,
    updated_at    timestamptz  NOT NULL,
    PRIMARY KEY (user_id, lesson_id, sentence_id)
);

CREATE INDEX ix_user_sentence_mistakes_recent ON user_sentence_mistakes (user_id, updated_at DESC);
