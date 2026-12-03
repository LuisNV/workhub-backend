package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.lesson.internal.LessonModels.*;
import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.thanh.workhub.platform.security.CmsAuthorization;
import com.thanh.workhub.learning.LearningActivity;
import com.thanh.workhub.platform.web.ApiException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class LessonService {
    private static final Set<String> TOPICS = Set.of("Hội thoại hằng ngày", "Truyện ngắn", "Du lịch", "Mua sắm");
    private static final Set<String> LEVELS = Set.of("Dễ · gợi ý pinyin", "Vừa · gợi ý số chữ", "Khó · không gợi ý");
    private static final Pattern VIDEO_PATH = Pattern.compile("^/(?:shorts|embed|live|v)/([^/]+)(?:/.*)?$");
    private static final double TIME_EPSILON = 1e-9;
    private final LessonStore store;
    private final CmsAuthorization cmsAuthorization;
    private final LearningActivity activity;

    LessonService(LessonStore store, CmsAuthorization cmsAuthorization, LearningActivity activity) {
        this.store = store;
        this.cmsAuthorization = cmsAuthorization;
        this.activity = activity;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(boolean liveOnly, Integer hskLevel, String topic, String status, String query, int page, int size) {
        if ((hskLevel != null && (hskLevel < 1 || hskLevel > 6))
                || (!topic.isEmpty() && !TOPICS.contains(topic))
                || (!status.isEmpty() && !status.equals("draft") && !status.equals("live"))
                || query.length() > 200 || page < 0 || size < 1 || size > 100) {
            throw bad("Bộ lọc hoặc phân trang bài nghe không hợp lệ");
        }
        var params = new MapSqlParameterSource("liveOnly", liveOnly)
                .addValue("hsk", hskLevel == null ? 0 : hskLevel)
                .addValue("topic", topic).addValue("status", status).addValue("query", query.strip())
                .addValue("offset", (long) page * size).addValue("size", size);
        long count = store.count(params);
        var cards = (long) page * size >= count ? List.<Card>of()
                : store.list(params).stream().map(LessonService::card).toList();
        return new Page(cards, page, size, count, count / size + (count % size == 0 ? 0 : 1));
    }

    @Transactional
    public ListenCount listen(UUID id, long userId, UUID playbackId) {
        long count = store.lockPublishedListenCount(id).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        if (store.recordPlayback(id, userId, playbackId)) {
            count = store.incrementListenCount(id);
            activity.record(userId);
        }
        return new ListenCount(Long.toString(count));
    }

    Detail get(UUID id, boolean liveOnly) {
        return store.find(id, liveOnly).map(LessonService::detail)
                .orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
    }

    @Transactional
    public Detail create(Content content, LessonMedia.Stored media) {
        if (content.revision() != null) throw bad("Không gửi revision khi tạo bài nghe");
        UUID id = UUID.randomUUID();
        Double duration = media == null ? null : media.duration();
        validate(content, duration, media != null);
        var row = store.insert(id, canonicalMediaUrl(id, content, duration));
        if (media != null) store.saveMedia(id, media);
        return detail(row, duration);
    }

    @Transactional
    public Detail update(UUID id, Content content, LessonMedia.Stored media) {
        if (content.revision() == null) throw bad("Cần revision từ lần đọc hoặc lưu gần nhất");
        var current = store.find(id, false).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        if (current.revision() != content.revision()) throw stale();
        boolean sourceIsFile = content.videoSource().equals("file");
        Double duration = media != null ? Double.valueOf(media.duration()) : sourceIsFile ? current.mediaDuration() : null;
        validate(content, duration, media != null);
        var row = store.update(id, canonicalMediaUrl(id, content, duration)).orElseThrow(LessonService::stale);
        if (media != null) store.saveMedia(id, media);
        else if (!sourceIsFile && current.mediaDuration() != null) store.removeMedia(id);
        return detail(row, duration);
    }

    @Transactional
    public void delete(UUID id, long revision, long userId) {
        if (revision < 1) throw bad("revision phải là số nguyên dương");
        var row = store.lockForDeletion(id).filter(state -> !state.deleted())
                .orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        requireAdminIfPublished(row, userId, "xóa");
        if (row.revision() != revision) throw stale();
        store.setDeleted(id, true);
    }

    @Transactional
    public Detail restore(UUID id, Long revision, long userId) {
        if (revision != null && revision < 1) throw bad("revision phải là số nguyên dương");
        var row = store.lockForDeletion(id).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
        requireAdminIfPublished(row, userId, "khôi phục");
        if (!row.deleted()) {
            if (revision != null && revision + 1 == row.revision()) return get(id, false);
            throw new ApiException(DATA_CONFLICT, "Bài nghe chưa bị xóa hoặc đã được khôi phục.");
        }
        if (revision != null && row.revision() != revision) throw stale();
        store.setDeleted(id, false);
        return get(id, false);
    }

    private void requireAdminIfPublished(LessonStore.DeletionState row, long userId, String action) {
        if (row.status().equals("live") && !cmsAuthorization.roles(userId).contains("ADMIN")) {
            throw new ApiException(FORBIDDEN, "Chỉ quản trị viên được " + action + " bài đã đăng.");
        }
    }

    LessonMedia.Stored media(UUID id, boolean liveOnly) {
        return store.media(id, liveOnly).orElseThrow(() -> new ApiException(LESSON_NOT_FOUND));
    }

    private static Content canonicalMediaUrl(UUID id, Content content, Double duration) {
        return content.videoSource().equals("file") && duration != null
                ? content.withVideoUrl("/api/v1/lessons/" + id + "/media") : content;
    }

    private static ApiException stale() {
        return new ApiException(DATA_CONFLICT, "Bài nghe đã được cập nhật. Tải lại trước khi lưu.");
    }

    private static void validate(Content content, Double fileDuration, boolean uploaded) {
        if (!TOPICS.contains(content.topic()) || !LEVELS.contains(content.dictationLevel())) {
            throw bad("Chủ đề hoặc mức độ chép chính tả không hợp lệ");
        }
        if (content.coverText().codePointCount(0, content.coverText().length()) > 8) {
            throw bad("Chữ ảnh bìa tối đa 8 ký tự");
        }
        boolean live = content.status().equals("live");
        var video = content.youtube();
        Double duration = durationSeconds(content, fileDuration);
        if (content.videoSource().equals("youtube")) {
            if (uploaded) throw bad("Chỉ gửi tệp với nguồn file");
            if (!content.videoUrl().isEmpty()) throw bad("video_url phải để trống với nguồn YouTube");
            if (video != null) validateVideo(video);
        } else if (video != null) {
            throw bad("youtube phải để trống với nguồn tệp");
        }
        if (live && (content.coverText().isBlank() || duration == null || duration > 180 + TIME_EPSILON
                || content.sentences().isEmpty())) {
            throw bad("Khi đăng, cần chữ ảnh bìa, nguồn phát tối đa 180 giây và ít nhất một câu");
        }
        Set<String> ids = new HashSet<>();
        double lastEnd = 0;
        for (var sentence : content.sentences()) {
            if (!ids.add(sentence.id())) throw bad("ID các câu trong bài nghe phải khác nhau");
            Double start = sentence.start();
            Double end = sentence.end();
            if (!validTime(start) || !validTime(end)) throw bad("Mốc câu phải là số giây không âm");
            if (live) {
                if (start == null || end == null || end <= start || start < lastEnd
                        || end > duration + TIME_EPSILON) {
                    throw bad("Các câu phải có đủ mốc, theo thứ tự, không chồng nhau và nằm trong đoạn bài nghe");
                }
                lastEnd = end;
            }
        }
    }

    private static void validateVideo(YouTube video) {
        if (!video.videoId().equals(videoIdFrom(video.url()))) throw bad("Link YouTube không khớp video_id");
        if (!validTime(video.clipStart()) || !validTime(video.clipEnd()) || !validTime(video.videoDuration())
                || (video.videoDuration() != null && video.videoDuration() <= 0)) {
            throw bad("Mốc video và thời lượng phải hợp lệ");
        }
        if (video.clipStart() != null && video.clipEnd() != null && video.clipEnd() <= video.clipStart()) {
            throw bad("Mốc cuối đoạn phải sau mốc đầu");
        }
        if (video.videoDuration() != null && video.clipEnd() != null
                && video.clipEnd() > video.videoDuration() + 0.5) {
            throw bad("Mốc cuối đoạn vượt thời lượng video gốc");
        }
    }

    private static String videoIdFrom(String input) {
        try {
            String url = input.strip();
            URI uri = URI.create(url.matches("(?is)^https?://.*") ? url : "https://" + url);
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() != -1) return null;
            String host = uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("^(www|m|music)\\.", "");
            String path = uri.getPath();
            if (host.equals("youtu.be")) return path.isEmpty() ? null : path.substring(1).split("/", -1)[0];
            if (!host.equals("youtube.com") && !host.equals("youtube-nocookie.com")) return null;
            if (!path.equals("/watch")) {
                var match = VIDEO_PATH.matcher(path);
                return match.matches() ? match.group(1) : null;
            }
            if (uri.getRawQuery() == null) return null;
            for (String field : uri.getRawQuery().split("&")) {
                String[] pair = field.split("=", 2);
                if (pair.length == 2 && URLDecoder.decode(pair[0], StandardCharsets.UTF_8).equals("v")) {
                    return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                }
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    private static boolean validTime(Double time) {
        return time == null || (Double.isFinite(time) && time >= 0);
    }

    private static Double clipDuration(YouTube video) {
        if (video == null || video.clipStart() == null || video.clipEnd() == null) return null;
        return video.clipEnd() - video.clipStart();
    }

    static Double durationSeconds(Content content, Double mediaDuration) {
        return content.videoSource().equals("file") ? mediaDuration : clipDuration(content.youtube());
    }

    private static String duration(Content c, Double mediaDuration) {
        Double length = durationSeconds(c, mediaDuration);
        if (length == null) return "";
        long seconds = (long) Math.floor(length + TIME_EPSILON);
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static Detail detail(LessonStore.Row row) {
        return detail(row, row.mediaDuration());
    }

    private static Detail detail(LessonStore.Row row, Double mediaDuration) {
        return new Detail(row.id(), row.revision(), duration(row.content(), mediaDuration),
                Long.toString(row.listenCount()), mediaDuration, row.content());
    }

    private static Card card(LessonStore.Row row) {
        var c = row.content();
        return new Card(row.id(), row.revision(), c.title(), c.coverText(), c.topic(), c.hskLevel(), c.coverGradient(),
                duration(c, row.mediaDuration()), Long.toString(row.listenCount()), c.status(), c.videoSource(), c.sentences().size());
    }

    private static ApiException bad(String message) {
        return new ApiException(BAD_REQUEST, message);
    }
}
