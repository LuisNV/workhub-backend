package com.thanh.workhub.lesson.internal;

import static com.thanh.workhub.platform.web.ErrorCode.INTERNAL_ERROR;

import com.thanh.workhub.platform.media.UploadedMedia;
import com.thanh.workhub.platform.web.ApiException;
import java.io.IOException;
import java.nio.file.Files;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class LessonMedia {
    private final UploadedMedia parser;

    LessonMedia(UploadedMedia parser) {
        this.parser = parser;
    }

    Stored read(MultipartFile upload) {
        if (upload == null) return null;
        String extension = UploadedMedia.extension(upload);
        String mimeType = switch (extension) {
            case "mp3" -> "audio/mpeg";
            case "m4a" -> "audio/mp4";
            default -> "video/mp4";
        };
        try {
            var file = Files.createTempFile("workhub-lesson-", "." + extension);
            try {
                upload.transferTo(file);
                return new Stored(mimeType, parser.duration(file, extension), Files.readAllBytes(file));
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new ApiException(INTERNAL_ERROR, "Không thể xử lý tệp bài nghe");
        }
    }

    record Stored(String mimeType, double duration, byte[] data) {}
}
