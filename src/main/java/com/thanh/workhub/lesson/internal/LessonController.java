package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.lesson.internal.LessonModels.*;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class LessonController {
    private final LessonService lessons;

    LessonController(LessonService lessons) {
        this.lessons = lessons;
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

    @PostMapping("/admin/lessons")
    ResponseEntity<Detail> create(@Valid @RequestBody Content request) {
        Detail detail = lessons.create(request);
        return ResponseEntity.created(URI.create("/api/v1/admin/lessons/" + detail.id())).body(detail);
    }

    @PutMapping("/admin/lessons/{id}")
    Detail update(@PathVariable UUID id, @Valid @RequestBody Content request) {
        return lessons.update(id, request);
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
}
