package com.thanh.workhub.lesson;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanh.workhub.platform.media.UploadedMedia;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = "app.cloudinary.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
class ListeningLessonDatabaseTest {
    private static final String ADMIN = "/api/v1/admin/lessons";
    private static final String PLAYER = "/api/v1/lessons";

    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @MockitoBean UploadedMedia uploadedMedia;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM listening_lessons");
        jdbc.update("DELETE FROM user_learning_days");
        jdbc.update("DELETE FROM cms_user_roles WHERE user_id = 1 AND role = 'ADMIN'");
        jdbc.update("INSERT INTO cms_user_roles(user_id, role) VALUES (1, 'EDITOR') ON CONFLICT DO NOTHING");
    }

    @Test
    void savesAndMergesProgressAcrossDevicesAndResetsOnNewRevision() throws Exception {
        var lesson = payload("live");
        ((com.fasterxml.jackson.databind.node.ArrayNode) lesson.path("sentences"))
                .addObject().put("id", "sentence-2").put("start", 7).put("end", 10)
                .put("text", "十五块").put("pinyin", "shí wǔ kuài").put("vi", "Mười lăm tệ");
        String id = create(lesson).path("id").asText();
        String endpoint = PLAYER + "/" + id + "/progress";
        mvc.perform(get(endpoint)).andExpect(status().isUnauthorized());
        mvc.perform(get(endpoint).with(editor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.position_seconds").value(0))
                .andExpect(jsonPath("$.data.completed_sentence_ids").isEmpty());

        var firstDevice = "{\"revision\":1,\"position_seconds\":6.5,\"completed_sentence_ids\":[\"sentence-1\"]}";
        var secondDevice = "{\"revision\":1,\"position_seconds\":10,\"completed_sentence_ids\":[\"sentence-2\"]}";
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> saveProgress(endpoint, firstDevice).getResponse().getStatus());
            var second = executor.submit(() -> saveProgress(endpoint, secondDevice).getResponse().getStatus());
            assertThat(java.util.List.of(first.get(), second.get())).containsExactly(200, 200);
        }
        mvc.perform(get(endpoint).with(editor()))
                .andExpect(jsonPath("$.data.completed_sentence_ids[0]").value("sentence-1"))
                .andExpect(jsonPath("$.data.completed_sentence_ids[1]").value("sentence-2"))
                .andExpect(jsonPath("$.data.completed").value(true))
                .andExpect(jsonPath("$.data.updated_at").isNotEmpty());
        mvc.perform(get(endpoint).with(jwt().jwt(j -> j.subject("9999"))))
                .andExpect(jsonPath("$.data.completed_sentence_ids").isEmpty());

        mvc.perform(put(ADMIN + "/" + id).with(editor()).contentType(MediaType.APPLICATION_JSON)
                        .content(lesson.put("revision", 1).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        assertThat(saveProgress(endpoint, firstDevice).getResponse().getStatus()).isEqualTo(409);
        mvc.perform(get(endpoint).with(editor())).andExpect(jsonPath("$.data.revision").value(2))
                .andExpect(jsonPath("$.data.completed").value(false))
                .andExpect(jsonPath("$.data.completed_sentence_ids").isEmpty());
        mvc.perform(get("/api/v1/users/me/learning-stats").with(editor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedLessons").value(1));
        mvc.perform(get("/api/v1/users/me/learning-stats").with(jwt().jwt(j -> j.subject("9999"))))
                .andExpect(jsonPath("$.data.completedLessons").value(0));
    }

    @Test
    void countsEachPlaybackOnceAndReturnsTheCountOnRead() throws Exception {
        String id = create(payload("live")).path("id").asText();
        String endpoint = PLAYER + "/" + id + "/listens";
        var playback = mapper.createObjectNode().put("playback_id", java.util.UUID.randomUUID().toString());
        mvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(playback.toString()))
                .andExpect(status().isUnauthorized());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(endpoint).with(editor()).contentType(MediaType.APPLICATION_JSON)
                            .content(playback.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.listen_count").value("1"));
        }
        mvc.perform(get(PLAYER + "/" + id).with(editor()))
                .andExpect(jsonPath("$.data.listen_count").value("1"));
        mvc.perform(get(PLAYER).with(editor()))
                .andExpect(jsonPath("$.data.items[0].listen_count").value("1"));
        String draftId = create(payload("draft")).path("id").asText();
        mvc.perform(post(PLAYER + "/" + draftId + "/listens").with(editor())
                        .contentType(MediaType.APPLICATION_JSON).content(playback.toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsProgressForUnpublishedLessonsInvalidTimesAndUnknownSentences() throws Exception {
        String draft = create(payload("draft")).path("id").asText();
        String draftProgress = PLAYER + "/" + draft + "/progress";
        mvc.perform(get(draftProgress).with(editor())).andExpect(status().isNotFound());
        String input = "{\"revision\":1,\"position_seconds\":%s,\"completed_sentence_ids\":[\"%s\"]}";
        assertThat(saveProgress(draftProgress, input.formatted("2", "sentence-1")).getResponse().getStatus())
                .isEqualTo(404);

        String live = create(payload("live")).path("id").asText();
        String liveProgress = PLAYER + "/" + live + "/progress";
        assertThat(saveProgress(liveProgress, input.formatted("76", "sentence-1")).getResponse().getStatus())
                .isEqualTo(400);
        assertThat(saveProgress(liveProgress, input.formatted("2", "unknown")).getResponse().getStatus())
                .isEqualTo(400);
    }

    private org.springframework.test.web.servlet.MvcResult saveProgress(String endpoint, String body) throws Exception {
        return mvc.perform(put(endpoint).with(editor()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn();
    }

    @Test
    void acceptsMultipartOnAdminTranscriptRouteAndEnforcesAuthorization() throws Exception {
        String endpoint = "/api/v1/admin/audio/transcripts";
        var file = new MockMultipartFile("file", "bad.wav", "audio/wav", new byte[]{1});
        mvc.perform(multipart(endpoint).file(file)).andExpect(status().isUnauthorized());
        mvc.perform(multipart(endpoint).file(file).with(jwt().jwt(j -> j.subject("9999"))))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(endpoint).file(file).with(editor())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void savesUploadedMediaWithDraftAndPublishesWithoutReupload() throws Exception {
        when(uploadedMedia.duration(any(), eq("mp3"))).thenReturn(12.75);
        var payload = payload("draft").put("video_source", "file").put("video_url", "lesson.mp3");
        payload.putNull("youtube");
        var lesson = new MockMultipartFile("lesson", "", "application/json", mapper.writeValueAsBytes(payload));
        byte[] audio = {1, 2, 3, 4};
        var file = new MockMultipartFile("file", "lesson.MP3", "audio/mpeg", audio);
        var created = mvc.perform(multipart(ADMIN).file(lesson).file(file).with(editor()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.media_duration_seconds").value(12.75))
                .andReturn().getResponse();
        var data = mapper.readTree(created.getContentAsByteArray()).path("data");
        String id = data.path("id").asText();
        String media = PLAYER + "/" + id + "/media";
        assertThat(data.path("video_url").asText()).isEqualTo(media);
        mvc.perform(get(media).with(jwt())).andExpect(status().isNotFound());
        mvc.perform(get(ADMIN + "/" + id + "/media").with(editor()))
                .andExpect(status().isOk()).andExpect(content().bytes(audio));

        payload.put("status", "live").put("revision", 1);
        mvc.perform(put(ADMIN + "/" + id).with(editor()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(payload)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(get(media).with(jwt()).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent()).andExpect(header().string("Content-Range", "bytes 1-2/4"))
                .andExpect(content().bytes(new byte[]{2, 3}));

        var stale = new MockMultipartFile("lesson", "", "application/json", mapper.writeValueAsBytes(payload));
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT, ADMIN + "/" + id).file(stale).file(file).with(editor()))
                .andExpect(status().isConflict());
        mvc.perform(get(media).with(jwt())).andExpect(content().bytes(audio));
    }

    @Test
    void deletesDraftWithRevisionAndAllowsUndoOnlyForThatDeletion() throws Exception {
        String id = create(payload("draft")).path("id").asText();
        String endpoint = ADMIN + "/" + id;
        mvc.perform(get(ADMIN).with(editor())).andExpect(jsonPath("$.data.items[0].revision").value(1));
        mvc.perform(delete(endpoint).param("revision", "1")).andExpect(status().isUnauthorized());
        mvc.perform(delete(endpoint).with(editor())).andExpect(status().isBadRequest());
        mvc.perform(delete(endpoint).param("revision", "2").with(editor())).andExpect(status().isConflict());
        mvc.perform(delete(endpoint).param("revision", "1").with(editor()))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        mvc.perform(get(endpoint).with(editor())).andExpect(status().isNotFound());
        mvc.perform(get(ADMIN).with(editor())).andExpect(jsonPath("$.data.totalItems").value(0));
        mvc.perform(post(endpoint + "/restore").param("revision", "1").with(editor())).andExpect(status().isConflict());
        mvc.perform(post(endpoint + "/restore").param("revision", "2").with(editor()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(3))
                .andExpect(jsonPath("$.data.status").value("draft"));
        mvc.perform(delete(endpoint).param("revision", "3").with(editor())).andExpect(status().isNoContent());
        mvc.perform(post(endpoint + "/restore").param("revision", "2").with(editor())).andExpect(status().isConflict());
    }

    @Test
    void requiresAdminForPublishedLessonsAndKeepsUploadedMediaOnUndo() throws Exception {
        when(uploadedMedia.duration(any(), eq("mp3"))).thenReturn(12.75);
        var payload = payload("live").put("video_source", "file").put("video_url", "");
        payload.putNull("youtube");
        byte[] audio = {1, 2, 3, 4};
        var upload = mvc.perform(multipart(ADMIN)
                        .file(new MockMultipartFile("lesson", "", "application/json", mapper.writeValueAsBytes(payload)))
                        .file(new MockMultipartFile("file", "lesson.mp3", "audio/mpeg", audio)).with(editor()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String id = mapper.readTree(upload.getContentAsByteArray()).path("data").path("id").asText();
        String endpoint = ADMIN + "/" + id;
        String player = PLAYER + "/" + id;
        mvc.perform(delete(endpoint).param("revision", "1").with(editor())).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO cms_user_roles(user_id, role) VALUES (1, 'ADMIN')");
        mvc.perform(get("/api/v1/auth/me").with(editor()))
                .andExpect(jsonPath("$.data.roles[0]").value("ADMIN"));
        mvc.perform(delete(endpoint).param("revision", "1").with(editor())).andExpect(status().isNoContent());
        mvc.perform(get(player).with(jwt())).andExpect(status().isNotFound());
        mvc.perform(get(player + "/media").with(jwt())).andExpect(status().isNotFound());
        mvc.perform(get(endpoint + "/media").with(editor())).andExpect(status().isNotFound());
        mvc.perform(get(PLAYER).with(jwt())).andExpect(jsonPath("$.data.totalItems").value(0));
        jdbc.update("DELETE FROM cms_user_roles WHERE user_id = 1 AND role = 'ADMIN'");
        mvc.perform(post(endpoint + "/restore").param("revision", "2").with(editor()))
                .andExpect(status().isForbidden());
        jdbc.update("INSERT INTO cms_user_roles(user_id, role) VALUES (1, 'ADMIN')");
        mvc.perform(post(endpoint + "/restore").param("revision", "2").with(editor()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("live"));
        mvc.perform(get(player + "/media").with(jwt())).andExpect(content().bytes(audio));
    }

    @Test
    void createsDraftPublishesAndReturnsOnlyLiveContentToLearners() throws Exception {
        var payload = payload("draft");
        payload.put("cover_text", "");
        payload.putNull("youtube");
        payload.putArray("sentences");
        var draft = create(payload);
        String id = draft.path("id").asText();
        assertThat(draft.path("revision").asLong()).isEqualTo(1);
        mvc.perform(get(PLAYER + "/" + id).with(jwt())).andExpect(status().isNotFound());
        mvc.perform(get(PLAYER).with(jwt())).andExpect(jsonPath("$.data.totalItems").value(0));
        mvc.perform(get(ADMIN + "/" + id).with(editor()))
                .andExpect(jsonPath("$.data.status").value("draft"));

        mvc.perform(put(ADMIN + "/" + id).with(editor()).contentType(MediaType.APPLICATION_JSON)
                        .content(payload("live").put("revision", 1).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2))
                .andExpect(jsonPath("$.data.duration").value("01:15"));
        mvc.perform(get(PLAYER + "/" + id).with(jwt()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.youtube.clip_start").value(260))
                .andExpect(jsonPath("$.data.sentences[0].start").value(2))
                .andExpect(jsonPath("$.data.sentences[0].vi").value("Cái này bao nhiêu tiền?"));
        mvc.perform(get(PLAYER).with(jwt()).param("topic", "Mua sắm").param("hskLevel", "1"))
                .andExpect(jsonPath("$.data.items[0].id").value(id));
    }

    @Test
    void validatesPublishAndSupportsSearchPaginationAndPermissions() throws Exception {
        mvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN).with(jwt().jwt(j -> j.subject("9999")))).andExpect(status().isForbidden());
        mvc.perform(get(PLAYER)).andExpect(status().isUnauthorized());
        create(payload("live"));
        create(payload("draft"));
        mvc.perform(get(ADMIN).with(editor()).param("q", "BAO NHIÊU").param("hskLevel", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.items[0].sentence_count").value(1))
                .andExpect(jsonPath("$.data.items[0].sentences").doesNotExist());
        mvc.perform(get(ADMIN).with(editor()).param("status", "draft").param("page", "2"))
                .andExpect(jsonPath("$.data.totalItems").value(1)).andExpect(jsonPath("$.data.items").isEmpty());
        var invalid = payload("live");
        ((ObjectNode) invalid.path("sentences").get(0)).put("end", 80);
        mvc.perform(post(ADMIN).with(editor()).contentType(MediaType.APPLICATION_JSON).content(invalid.toString()))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ADMIN).with(editor()).param("size", "101")).andExpect(status().isBadRequest());
        var mismatch = payload("live");
        ((ObjectNode) mismatch.path("youtube")).put("url", "https://youtu.be/AAAAAAAAAAA");
        mvc.perform(post(ADMIN).with(editor()).contentType(MediaType.APPLICATION_JSON).content(mismatch.toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyOneConcurrentUpdateWithSameRevisionSucceeds() throws Exception {
        String id = create(payload("draft")).path("id").asText();
        String request = payload("live").put("revision", 1).toString();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> updateStatus(id, request));
            var second = executor.submit(() -> updateStatus(id, request));
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
    }

    private int updateStatus(String id, String request) throws Exception {
        return mvc.perform(put(ADMIN + "/" + id).with(editor()).contentType(MediaType.APPLICATION_JSON)
                .content(request)).andReturn().getResponse().getStatus();
    }

    private com.fasterxml.jackson.databind.JsonNode create(ObjectNode request) throws Exception {
        var response = mvc.perform(post(ADMIN).with(editor()).contentType(MediaType.APPLICATION_JSON)
                        .content(request.toString())).andExpect(status().isCreated())
                .andExpect(header().exists("Location")).andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).path("data");
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor editor() {
        return jwt().jwt(j -> j.subject("1"));
    }

    private ObjectNode payload(String status) throws Exception {
        return ((ObjectNode) mapper.readTree("""
                {"title":"Hỏi giá","cover_text":"问价格","topic":"Mua sắm","hsk_level":1,"cover_gradient":0,
                 "video_source":"youtube","video_url":"",
                 "youtube":{"url":"https://youtu.be/q8Tz3mLr0Vk","video_id":"q8Tz3mLr0Vk","title":"",
                            "video_duration":510,"clip_start":260,"clip_end":335},
                 "dictation_level":"Dễ · gợi ý pinyin",
                 "sentences":[{"id":"sentence-1","start":2,"end":6.5,"text":"这个多少钱？",
                               "pinyin":"zhè ge duō shǎo qián","vi":"Cái này bao nhiêu tiền?"}]}
                """)).put("status", status);
    }
}
