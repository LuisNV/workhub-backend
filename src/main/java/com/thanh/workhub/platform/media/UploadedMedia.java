package com.thanh.workhub.platform.media;

import static com.thanh.workhub.platform.web.ErrorCode.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanh.workhub.platform.web.ApiException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class UploadedMedia {
    public static final long MAX_BYTES = 24_000_000;
    private static final Set<String> EXTENSIONS = Set.of("m4a", "mp3", "mp4");
    private final ObjectMapper mapper;
    private final String ffprobe;

    UploadedMedia(ObjectMapper mapper, @Value("${app.transcript.ffprobe:ffprobe}") String ffprobe) {
        this.mapper = mapper;
        this.ffprobe = ffprobe;
    }

    public static String extension(MultipartFile file) {
        if (file.isEmpty()) throw invalid("Tệp audio hoặc video đang trống");
        if (file.getSize() > MAX_BYTES) {
            throw new ApiException(TRANSCRIPT_TOO_LONG, "Tệp tối đa 24 MB");
        }
        String name = file.getOriginalFilename();
        String extension = name == null || !name.contains(".") ? ""
                : name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(extension)) throw invalid("Chỉ hỗ trợ tệp M4A, MP3 hoặc MP4");
        return extension;
    }

    public double duration(Path file, String extension) throws IOException {
        Path output = file.resolveSibling(file.getFileName() + ".probe.json");
        try {
            return probeDuration(file, extension, output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private double probeDuration(Path file, String extension, Path output) throws IOException {
        var builder = new ProcessBuilder(ffprobe, "-v", "error", "-protocol_whitelist", "file",
                "-f", extension.equals("mp3") ? "mp3" : "mov", "-select_streams", "a:0",
                "-show_entries", "stream=index:format=duration", "-of", "json", "-i", file.toString())
                .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().remove("GEMINI_API_KEY");
        builder.environment().remove("GROQ_API_KEY");
        Process probe = builder.start();
        try {
            if (!probe.waitFor(10, TimeUnit.SECONDS) || probe.exitValue() != 0) {
                throw invalid("Không đọc được tệp audio hoặc video");
            }
            try (var in = Files.newInputStream(output)) {
                var result = mapper.readTree(in);
                double duration = result.path("format").path("duration").asDouble(0);
                if (result.path("streams").isEmpty() || !Double.isFinite(duration) || duration <= 0) {
                    throw invalid("Tệp phải có track âm thanh và thời lượng hợp lệ");
                }
                return duration;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(TRANSCRIPT_UNAVAILABLE);
        } finally {
            if (probe.isAlive()) probe.destroyForcibly();
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(BAD_REQUEST, message);
    }
}
