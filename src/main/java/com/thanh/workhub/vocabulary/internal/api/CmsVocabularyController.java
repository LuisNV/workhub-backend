package com.thanh.workhub.vocabulary.internal.api;

import java.net.URI;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabRequest;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabResponse;
import com.thanh.workhub.vocabulary.internal.application.CmsVocabularyService;

@RestController
@RequestMapping("/api/v1/admin/vocab")
public class CmsVocabularyController {
    private final CmsVocabularyService service;
    public CmsVocabularyController(CmsVocabularyService service) { this.service = service; }

    @GetMapping
    public CmsVocabularyService.Page list(@RequestParam(required = false) Integer hskLevel,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.list(hskLevel, status, q, page, size);
    }

    @GetMapping("/{id}")
    public CmsVocabResponse get(@PathVariable UUID id) { return service.get(id); }

    @PostMapping
    public ResponseEntity<CmsVocabResponse> create(@Valid @RequestBody CmsVocabRequest request) {
        var value = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/admin/vocab/" + value.id())).body(value);
    }

    @PutMapping("/{id}")
    public CmsVocabResponse update(@PathVariable UUID id, @Valid @RequestBody CmsVocabRequest request) {
        return service.update(id, request);
    }

    @PatchMapping("/{id}/status")
    public CmsVocabResponse status(@PathVariable UUID id, @Valid @RequestBody StatusRequest request) {
        return service.changeStatus(id, request.status(), request.revision());
    }

    public record StatusRequest(@NotNull @Pattern(regexp = "draft|live") String status,
            @NotNull @PositiveOrZero Long revision) {}
}
