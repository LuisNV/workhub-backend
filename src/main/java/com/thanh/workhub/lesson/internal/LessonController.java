package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.lesson.internal.LessonModels.*;

import com.thanh.workhub.platform.security.CurrentUserId;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
class LessonController {
    private final LessonService lessons;
    private final LessonMedia lessonMedia;
    private final LessonProgressService progress;

    LessonController(LessonService lessons, LessonMedia lessonMedia, LessonProgressService progress) {
        this.lessons = lessons;
        this.lessonMedia = lessonMedia;
        this.progress = progress;
    }

    @GetMapping("/admin/lessons")
    Page cmsList(@RequestParam(required = false) Integer hskLevel, @RequestParam(defaultValue = "") String status,
                 @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
                 @RequestParam(defaultValue = "20") int size) {
        return lessons.list(false, hskLevel, "", status, q, page, size);
    }

    @GetMapping("/admin/lessons/{id}")
    Detail cmsGet(@PathVariable UUID id) {
        return lessons.get(id, false);
    }

    @PostMapping(value = "/admin/lessons", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Detail> create(@Valid @RequestBody Content request) {
        return created(lessons.create(request, null));
    }

    @PostMapping(value = "/admin/lessons", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Detail> createWithFile(@Valid @RequestPart("lesson") Content request,
                                         @RequestPart("file") MultipartFile file) {
        return created(lessons.create(request, lessonMedia.read(file)));
    }

    private static ResponseEntity<Detail> created(Detail detail) {
        return ResponseEntity.created(URI.create("/api/v1/admin/lessons/" + detail.id())).body(detail);
    }

    @PutMapping(value = "/admin/lessons/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Detail update(@PathVariable UUID id, @Valid @RequestBody Content request) {
        return lessons.update(id, request, null);
    }

    @PutMapping(value = "/admin/lessons/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Detail updateWithFile(@PathVariable UUID id, @Valid @RequestPart("lesson") Content request,
                          @RequestPart("file") MultipartFile file) {
        return lessons.update(id, request, lessonMedia.read(file));
    }

    @DeleteMapping("/admin/lessons/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID id, @RequestParam long revision, @CurrentUserId Long userId) {
        lessons.delete(id, revision, userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/admin/lessons/{id}/restore")
    Detail restore(@PathVariable UUID id, @RequestParam(required = false) Long revision,
                   @CurrentUserId Long userId) {
        return lessons.restore(id, revision, userId);
    }

    @GetMapping("/admin/lessons/{id}/media")
    ResponseEntity<Resource> cmsMedia(@PathVariable UUID id) {
        return media(id, false);
    }

    @GetMapping("/lessons/{id}/media")
    ResponseEntity<Resource> learnerMedia(@PathVariable UUID id) {
        return media(id, true);
    }

    private ResponseEntity<Resource> media(UUID id, boolean liveOnly) {
        var media = lessons.media(id, liveOnly);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(media.mimeType()))
                .cacheControl(CacheControl.noStore()).body(new ByteArrayResource(media.data()));
    }

    @GetMapping("/lessons")
    Page learnerList(@RequestParam(required = false) Integer hskLevel, @RequestParam(defaultValue = "") String topic,
                     @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return lessons.list(true, hskLevel, topic, "", "", page, size);
    }

    @GetMapping("/lessons/{id}")
    Detail learnerGet(@PathVariable UUID id) {
        return lessons.get(id, true);
    }

    @PostMapping("/lessons/{id}/listens")
    ListenCount recordListen(@PathVariable UUID id, @CurrentUserId Long userId,
                            @Valid @RequestBody ListenRequest request) {
        return lessons.listen(id, userId, request.playbackId());
    }

    @GetMapping("/lessons/{id}/progress")
    LessonProgressService.Result learnerProgress(@PathVariable UUID id, @CurrentUserId Long userId) {
        return progress.get(userId, id);
    }

    /** Kết quả chép một câu (điểm, vị trí chữ sai trong câu): cập nhật Sổ lỗi ở tab Ôn tập. */
    @PutMapping("/lessons/{id}/sentences/{sentenceId}/result")
    LessonProgressService.SentenceResult saveSentenceResult(@PathVariable UUID id, @PathVariable String sentenceId,
            @CurrentUserId Long userId, @Valid @RequestBody LessonProgressService.SentenceResultRequest request) {
        return progress.saveSentenceResult(userId, id, sentenceId, request);
    }

    @PutMapping("/lessons/{id}/progress")
    LessonProgressService.Result saveLearnerProgress(@PathVariable UUID id, @CurrentUserId Long userId,
                                                     @Valid @RequestBody LessonProgressService.Request request) {
        return progress.save(userId, id, request);
    }
}
