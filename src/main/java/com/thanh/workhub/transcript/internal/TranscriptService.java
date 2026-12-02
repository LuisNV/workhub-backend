package com.thanh.workhub.transcript.internal;

import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.thanh.workhub.platform.media.UploadedMedia;
import com.fasterxml.jackson.databind.JsonNode;
import com.ibm.icu.text.Transliterator;
import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.transcript.internal.TranscriptController.Cue;
import com.thanh.workhub.transcript.internal.TranscriptController.Request;
import com.thanh.workhub.transcript.internal.TranscriptController.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.HtmlUtils;

@Service
class TranscriptService {
    private static final Transliterator HAN_TO_PINYIN = Transliterator.getInstance("Han-Latin");

    private final YoutubeMedia youtube;
    private final SpeechTranscriber speech;
    private final UploadedMedia uploadedMedia;
    private final TranscriptTranslator translator;
    private final TranscriptVocabulary vocabulary;
    private final int maxSpeechSeconds;
    private final Semaphore capacity = new Semaphore(2);

    TranscriptService(YoutubeMedia youtube, SpeechTranscriber speech, TranscriptTranslator translator, UploadedMedia uploadedMedia,
                      TranscriptVocabulary vocabulary,
                      @Value("${app.transcript.max-speech-seconds:300}") int maxSpeechSeconds) {
        this.youtube = youtube;
        this.speech = speech;
        this.translator = translator;
        this.uploadedMedia = uploadedMedia;
        this.vocabulary = vocabulary;
        if (maxSpeechSeconds < 1 || maxSpeechSeconds > 600) {
            throw new IllegalArgumentException("Transcript speech limit must be between 1 and 600 seconds");
        }
        this.maxSpeechSeconds = maxSpeechSeconds;
    }

    Result transcript(Request request) {
        double start = request.start() == null ? 0 : request.start();
        double end = request.end() == null ? Double.POSITIVE_INFINITY : request.end();
        if ((request.start() == null) != (request.end() == null)
                || !Double.isFinite(start) || start < 0
                || (request.end() != null && (!Double.isFinite(end) || end <= start))) {
            throw new ApiException(BAD_REQUEST, "start và end phải cùng để trống hoặc thỏa mãn 0 ≤ start < end");
        }
        return run(request.translate(), deadline -> resolve(request.videoId(), start, end, deadline));
    }

    Result transcript(MultipartFile upload, boolean translate) {
        String extension = UploadedMedia.extension(upload);
        return run(translate, deadline -> {
            try (var workspace = new YoutubeMedia.Workspace(Files.createTempDirectory("workhub-upload-"))) {
                Path file = workspace.path().resolve("media." + extension);
                upload.transferTo(file);
                double duration = uploadedMedia.duration(file, extension);
                if (duration > maxSpeechSeconds) throw new ApiException(TRANSCRIPT_TOO_LONG);
                speech.requireConfigured();
                return recognized(file, 0, duration, deadline);
            } catch (IOException e) {
                throw new ApiException(TRANSCRIPT_UNAVAILABLE);
            }
        });
    }

    private Result run(boolean translate, java.util.function.LongFunction<Result> resolve) {
        if (!capacity.tryAcquire()) throw new ApiException(TRANSCRIPT_UNAVAILABLE);
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(165).toNanos();
            Result result = resolve.apply(deadline);
            return translate
                    ? vocabulary.annotate(result, translator.translate(result.cues(), deadline), deadline)
                    : result;
        } finally {
            capacity.release();
        }
    }

    private Result recognized(Path file, double from, double to, long deadline) {
        List<Cue> cues = speech.transcribe(file, from, to, deadline);
        if (cues.isEmpty()) throw new ApiException(TRANSCRIPT_NOT_FOUND);
        return new Result("speech", "zh", cues);
    }

    private Result resolve(String videoId, double start, double end, long deadline) {
        try (var workspace = new YoutubeMedia.Workspace(Files.createTempDirectory("workhub-transcript-"))) {
            JsonNode info = youtube.metadata(workspace.path(), videoId, deadline);
            double duration = info.path("duration").asDouble(0);
            if (info.path("is_live").asBoolean() || !Double.isFinite(duration) || duration <= 0) {
                throw new ApiException(BAD_REQUEST, "Video phải có thời lượng xác định và đã kết thúc phát trực tiếp");
            }
            if (start >= duration) throw new ApiException(BAD_REQUEST, "Mốc đầu nằm ngoài video");
            double finish = Math.min(end, duration);
            for (String source : List.of("captions", "auto_captions")) {
                boolean automatic = source.equals("auto_captions");
                JsonNode tracks = info.path(automatic ? "automatic_captions" : "subtitles");
                for (String language : chineseTracks(tracks, automatic)) {
                    JsonNode json = youtube.captions(workspace.path(), videoId, language, automatic, deadline);
                    List<Cue> cues = captionCues(json, start, finish);
                    if (!cues.isEmpty()) return new Result(source, language, cues);
                }
            }
            if (finish - start > maxSpeechSeconds) throw new ApiException(TRANSCRIPT_TOO_LONG);
            speech.requireConfigured();
            Path audio = youtube.audio(workspace.path(), videoId, start, finish, deadline);
            return recognized(audio, start, finish, deadline);
        } catch (IOException e) {
            throw new ApiException(TRANSCRIPT_UNAVAILABLE);
        }
    }

    private static List<String> chineseTracks(JsonNode tracks, boolean automatic) {
        List<String> languages = new ArrayList<>();
        tracks.fieldNames().forEachRemaining(language -> {
            if (!language.matches("(?i)zh(?:-[a-z0-9]{2,8})*")) return;
            String code = language.toLowerCase(Locale.ROOT);
            // Automatic translation tracks are advertised for almost every video. Only use
            // Chinese ASR originals, identified by the original suffix or an untranslated URL.
            for (JsonNode format : tracks.path(language)) {
                if (!format.path("ext").asText().equals("json3")) continue;
                if (!automatic || code.endsWith("-orig")
                        || (!format.path("url").asText().isBlank()
                            && !format.path("url").asText().contains("tlang="))) {
                    languages.add(language);
                    break;
                }
            }
        });
        return languages.stream().sorted(Comparator.comparingInt(TranscriptService::languagePreference)
                .thenComparing(Comparator.naturalOrder())).toList();
    }

    private static int languagePreference(String language) {
        String code = language.toLowerCase(Locale.ROOT);
        if (code.equals("zh")) return 0;
        return code.startsWith("zh-hans") || code.startsWith("zh-cn") ? 1 : 2;
    }

    static List<Cue> captionCues(JsonNode json, double start, double end) {
        List<Cue> cues = new ArrayList<>();
        for (JsonNode event : json.path("events")) {
            if (!event.path("tStartMs").isNumber()) continue;
            double time = event.path("tStartMs").asDouble() / 1000;
            double duration = event.path("dDurationMs").asDouble(0) / 1000;
            StringBuilder text = new StringBuilder();
            for (JsonNode segment : event.path("segs")) text.append(segment.path("utf8").asText(""));
            addCue(cues, time, duration > 0 ? time + duration : null, text.toString(), start, end);
        }
        return sorted(cues);
    }

    static void addCue(List<Cue> cues, double time, Double end, String text, double from, double to) {
        if (!Double.isFinite(time) || time < from || time >= to) return;
        text = HtmlUtils.htmlUnescape(text).replaceAll("<[^>]*>", "")
                .replaceAll("[\\s\\p{Z}]+", " ").strip();
        if (text.codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) return;
        Double finish = end != null && Double.isFinite(end) && end > time ? Math.min(end, to) : null;
        cues.add(new Cue(time, finish, text, pinyin(text)));
    }

    static String pinyin(String text) {
        synchronized (HAN_TO_PINYIN) {
            return HAN_TO_PINYIN.transliterate(text);
        }
    }

    static List<Cue> sorted(List<Cue> cues) {
        return cues.stream().distinct().sorted(Comparator.comparingDouble(Cue::start)).toList();
    }
}
