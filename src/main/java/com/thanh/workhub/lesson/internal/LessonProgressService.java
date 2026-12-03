package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.platform.web.ErrorCode.BAD_REQUEST;
import static com.thanh.workhub.platform.web.ErrorCode.DATA_CONFLICT;
import static com.thanh.workhub.platform.web.ErrorCode.LESSON_NOT_FOUND;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.thanh.workhub.learning.LearningActivity;
import com.thanh.workhub.platform.web.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class LessonProgressService {
    private static final LessonProgressStore.Progress EMPTY = new LessonProgressStore.Progress(0, List.of(), null);

    private final LessonStore lessons;
    private final LessonProgressStore progress;

    private final LearningActivity activity;

    LessonProgressService(LessonStore lessons, LessonProgressStore progress, LearningActivity activity) {
        this.lessons = lessons;
        this.progress = progress;
        this.activity = activity;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result get(long userId, UUID id) {
        var lesson = lessons.find(id, true).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        return result(lesson, progress.find(userId, id, lesson.revision()).orElse(EMPTY));
    }

    @Transactional
    public Result save(long userId, UUID id, Request request) {
        var lesson = lessons.lockPublished(id).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        if (lesson.revision() != request.revision()) {
            throw new ApiException(DATA_CONFLICT, "Bài nghe đã có phiên bản mới. Tải lại bài trước khi đồng bộ tiến độ.");
        }
        Double duration = LessonService.durationSeconds(lesson.content(), lesson.mediaDuration());
        double position = request.positionSeconds();
        if (!Double.isFinite(position) || position < 0 || duration == null || position > duration) {
            throw new ApiException(BAD_REQUEST, "Mốc nghe phải nằm trong thời lượng bài");
        }
        var sentenceIds = sentenceIds(lesson);
        var completed = request.completedSentenceIds().stream().distinct().toList();
        if (!new HashSet<>(sentenceIds).containsAll(completed)) {
            throw new ApiException(BAD_REQUEST, "ID câu đã hoàn thành phải thuộc phiên bản hiện tại của bài");
        }
        var saved = progress.save(userId, id, lesson.revision(), position, completed);
        var result = result(lesson, saved);
        if (result.completed()) {
            progress.markCompleted(userId, id);
        }
        if (position > 0 || !completed.isEmpty()) {
            activity.record(userId, saved.updatedAt().toInstant());
        }
        return result;
    }

    private static Result result(LessonStore.Row lesson, LessonProgressStore.Progress progress) {
        var sentences = sentenceIds(lesson);
        var completedSet = new HashSet<>(progress.completed());
        var completed = sentences.stream().filter(completedSet::contains).toList();
        return new Result(lesson.id(), lesson.revision(), progress.position(), completed,
                sentences.size(), !sentences.isEmpty() && completed.size() == sentences.size(), progress.updatedAt());
    }

    private static List<String> sentenceIds(LessonStore.Row lesson) {
        return lesson.content().sentences().stream().map(LessonModels.Sentence::id).toList();
    }

    record Request(@NotNull @Positive Long revision,
                   @JsonProperty("position_seconds") @NotNull Double positionSeconds,
                   @JsonProperty("completed_sentence_ids") @NotNull @Size(max = 500)
                   List<@NotBlank @Size(max = 100) String> completedSentenceIds) {}

    record Result(@JsonProperty("lesson_id") UUID lessonId, long revision,
                  @JsonProperty("position_seconds") double positionSeconds,
                  @JsonProperty("completed_sentence_ids") List<String> completedSentenceIds,
                  @JsonProperty("sentence_count") int sentenceCount, boolean completed,
                  @JsonProperty("updated_at") OffsetDateTime updatedAt) {}
}
