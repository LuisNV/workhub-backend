package com.thanh.workhub.transcript.internal;

import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.thanh.workhub.platform.media.UploadedMedia;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.platform.web.ApiException;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class YoutubeMedia {
    private static final long MAX_JSON_BYTES = 32L * 1024 * 1024;
    private final String ytDlp;
    private final ObjectMapper mapper;

    YoutubeMedia(@Value("${app.transcript.yt-dlp:yt-dlp}") String ytDlp, ObjectMapper mapper) {
        this.ytDlp = ytDlp;
        this.mapper = mapper;
    }

    JsonNode metadata(Path directory, String videoId, long deadline) throws IOException {
        Path output = directory.resolve("metadata.json");
        run(directory, videoId, output, deadline, 35, "--skip-download", "--dump-single-json");
        return readJson(output);
    }

    JsonNode captions(Path directory, String videoId, String language, boolean automatic, long deadline)
            throws IOException {
        Path output = directory.resolve((automatic ? "auto" : "manual") + "." + language + ".json3");
        String name = automatic ? "auto" : "manual";
        run(directory, videoId, null, deadline, 25, "--skip-download",
                automatic ? "--write-auto-subs" : "--write-subs",
                "--sub-langs", "^" + language + "$", "--sub-format", "json3", "-o", name + ".%(ext)s");
        return Files.isRegularFile(output) ? readJson(output) : mapper.createObjectNode();
    }

    Path audio(Path directory, String videoId, double start, double end, long deadline) throws IOException {
        String section = "*" + BigDecimal.valueOf(start).toPlainString()
                + "-" + BigDecimal.valueOf(end).toPlainString();
        run(directory, videoId, null, deadline, 75, "--download-sections", section,
                "-f", "bestaudio", "-x", "--audio-format", "mp3", "--audio-quality", "64K",
                "--postprocessor-args", "ExtractAudio+ffmpeg_o:-ac 1 -ar 16000",
                "-o", "speech.%(ext)s");
        Path audio = directory.resolve("speech.mp3");
        if (!Files.isRegularFile(audio) || Files.size(audio) == 0 || Files.size(audio) > UploadedMedia.MAX_BYTES) {
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
        return audio;
    }

    private JsonNode readJson(Path path) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > MAX_JSON_BYTES) {
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
        try (var input = Files.newInputStream(path)) {
            JsonNode json = mapper.readTree(input);
            if (json == null || !json.isObject()) throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
            return json;
        } catch (IOException e) {
            throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        }
    }

    private void run(Path directory, String videoId, Path output, long deadline, int maxSeconds, String... args) {
        long wait = Math.min(TimeUnit.SECONDS.toNanos(maxSeconds), deadline - System.nanoTime());
        if (wait <= 0) throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
        List<String> command = new ArrayList<>(List.of(ytDlp, "--ignore-config", "--no-playlist",
                "--no-progress", "--js-runtimes", "node", "--socket-timeout", "12", "--retries", "0",
                "--extractor-retries", "0", "--fragment-retries", "0"));
        command.addAll(List.of(args));
        command.add("--");
        command.add("https://www.youtube.com/watch?v=" + videoId);
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(output == null ? ProcessBuilder.Redirect.DISCARD
                            : ProcessBuilder.Redirect.to(output.toFile()));
            builder.environment().remove("GEMINI_API_KEY");
            builder.environment().remove("GROQ_API_KEY");
            process = builder.start();
        } catch (IOException e) {
            throw new ApiException(TRANSCRIPT_UNAVAILABLE, "Máy chủ chưa chạy được trình tải phụ đề và audio");
        }
        try {
            if (!process.waitFor(wait, TimeUnit.NANOSECONDS) || process.exitValue() != 0) {
                throw new ApiException(TRANSCRIPT_PROVIDER_FAILED);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(TRANSCRIPT_UNAVAILABLE);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }

    record Workspace(Path path) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            try (var files = Files.walk(path)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }
}
