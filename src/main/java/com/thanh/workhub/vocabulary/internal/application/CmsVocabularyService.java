package com.thanh.workhub.vocabulary.internal.application;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.platform.web.ErrorCode;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabRequest;
import com.thanh.workhub.vocabulary.internal.api.dto.CmsVocabResponse;
import com.thanh.workhub.vocabulary.internal.persistence.CmsVocabularyRepository;

@Service
public class CmsVocabularyService {
    private final CmsVocabularyRepository repository;
    private final String syllabus;
    public CmsVocabularyService(CmsVocabularyRepository repository, @Value("${app.hsk.syllabus}") String syllabus) {
        this.repository = repository;
        this.syllabus = syllabus;
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page list(Integer level, String status, String query, int page, int size) {
        if (level != null && (level < 1 || level > 9) || page < 0 || size < 1 || size > 100 || query.length() > 200) {
            throw bad("Bộ lọc không hợp lệ; page >= 0, size từ 1 đến 100, HSK từ 1 đến 9, q tối đa 200 ký tự");
        }
        if (status != null) checkStatus(status);
        String search = query.strip().toLowerCase(Locale.ROOT);
        long count = repository.count(syllabus, level, status, search);
        return new Page(repository.list(syllabus, level, status, search, (long) page * size, size),
                page, size, count, (count + size - 1) / size);
    }

    @Transactional(readOnly = true)
    public CmsVocabResponse get(UUID id) {
        return repository.find(syllabus, id).orElseThrow(() -> new ApiException(ErrorCode.HSK_WORD_NOT_FOUND));
    }

    @Transactional
    public CmsVocabResponse create(CmsVocabRequest request) {
        validateContent(request);
        if (request.revision() != null) throw bad("Không gửi revision khi tạo mới");
        repository.lockWrites();
        UUID id = UUID.randomUUID();
        checkDuplicate(id, request.hanzi().strip());
        repository.save(syllabus, id, request, true);
        return get(id);
    }

    @Transactional
    public CmsVocabResponse update(UUID id, CmsVocabRequest request) {
        validateContent(request);
        repository.lockWrites();
        var current = get(id);
        checkRevision(current, request.revision());
        if (request.hskLevel() != current.hskLevel()) {
            throw new ApiException(ErrorCode.DATA_CONFLICT,
                    "Không đổi cấp HSK của từ đã tạo vì cấp là một phần khóa tiến độ Mobile");
        }
        if (!current.hanzi().equals(request.hanzi().strip())) checkDuplicate(id, request.hanzi().strip());
        repository.save(syllabus, id, request, false);
        return get(id);
    }

    @Transactional
    public CmsVocabResponse changeStatus(UUID id, String status, long revision) {
        checkStatus(status);
        repository.lockWrites();
        var v = get(id);
        checkRevision(v, revision);
        var request = new CmsVocabRequest(v.hanzi(), v.pinyin(), v.meaningVi(), v.partOfSpeech(),
                v.shortNote(), v.hskLevel(), v.orderInLevel(), status, v.audioUrl(), v.hanVietMeaning(),
                v.characters(), v.examples(), revision);
        validateContent(request);
        repository.save(syllabus, id, request, false);
        return get(id);
    }

    private void checkDuplicate(UUID id, String hanzi) {
        if (repository.duplicate(syllabus, id, hanzi)) {
            throw new ApiException(ErrorCode.DATA_CONFLICT, "Từ " + hanzi + " đã có trong kho");
        }
    }

    private static void checkRevision(CmsVocabResponse current, Long revision) {
        if (revision == null) throw bad("Cần revision từ lần đọc gần nhất");
        if (revision != current.revision()) throw new ApiException(ErrorCode.DATA_CONFLICT,
                "Từ đã được cập nhật; tải lại trước khi lưu");
    }

    static void validateContent(CmsVocabRequest value) {
        checkStatus(value.status());
        if (value.hanzi().codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) {
            throw bad("Từ phải chứa chữ Hán");
        }
        if (value.status().equals("live") && (value.pinyin().isBlank() || value.meaningVi().isBlank()
                || value.pinyin().matches(".*[1-5].*"))) {
            throw bad("Xuất bản cần pinyin không dùng số thanh và nghĩa tiếng Việt");
        }
        String audio = value.audioUrl().strip();
        if (!audio.isEmpty()) {
            try {
                URI uri = URI.create(audio);
                boolean relative = audio.startsWith("/audio/") && !audio.contains("\\") && !audio.contains("..");
                boolean https = "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
                if (!relative && !https) throw new IllegalArgumentException();
            } catch (IllegalArgumentException e) { throw bad("Audio cần URL HTTPS hoặc đường dẫn /audio/..."); }
        }
    }

    private static void checkStatus(String status) {
        if (!"draft".equals(status) && !"live".equals(status)) throw bad("status phải là draft hoặc live");
    }
    private static ApiException bad(String message) { return new ApiException(ErrorCode.BAD_REQUEST, message); }
    public record Page(List<CmsVocabResponse> items, int page, int size, long totalItems, long totalPages) {}
}
