package com.thanh.workhub.vocabulary;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "app.jwt.secret-base64=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
@Transactional
class CmsVocabularyDatabaseTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired com.thanh.workhub.vocabulary.internal.persistence.HskVocabularyQueries queries;
    @Autowired com.thanh.workhub.vocabulary.internal.persistence.HskProgressRepository progress;
    static final String URL = "/api/v1/admin/vocab";
    long userId;

    @BeforeEach
    void grant() {
        userId = jdbc.queryForObject("SELECT id FROM app_users WHERE phone = '0901234567'", Long.class);
        jdbc.update("INSERT INTO cms_user_roles(user_id, role) VALUES (?, 'EDITOR')", userId);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor user() {
        return jwt().jwt(j -> j.subject(Long.toString(userId)));
    }

    private String payload(String hanzi, String state) {
        return """
                {"hanzi":"%s","pinyin":"xué xí","meaning_vi":"học tập","part_of_speech":"Động từ",
                 "short_note":"Ghi chú","hsk_level":1,"order_in_level":2,"status":"%s",
                 "audio_url":"https://example.com/audio.mp3","han_viet_meaning":"học tập",
                 "characters":[{"char":"学","han_viet":"học","meaning":"học","components":[],"mnemonic":"Gợi nhớ"}],
                 "examples":[{"hanzi":"我学习中文。","pinyin":"Wǒ xuéxí Zhōngwén.","meaning_vi":"Tôi học tiếng Trung.","note":"Ví dụ"}]}
                """.formatted(hanzi, state);
    }

    private JsonNode create(String hanzi, String state) throws Exception {
        var response = mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(payload(hanzi, state)))
                .andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return mapper.readTree(response).get("data");
    }

    @Test void authorizationAndRevocation() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(jwt().jwt(j -> j.subject("999999"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user())).andExpect(status().isOk());
        jdbc.update("DELETE FROM cms_user_roles WHERE user_id = ?", userId);
        mvc.perform(get(URL).with(user())).andExpect(status().isForbidden());
        mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(payload("测试词", "draft")))
                .andExpect(status().isForbidden());
    }

    @Test void roundTripFiltersAndExamples() throws Exception {
        JsonNode v = create("测试词", "draft");
        mvc.perform(get(URL + "/" + v.get("id").asText()).with(user()))
                .andExpect(jsonPath("$.data.characters[0].char").value("学"))
                .andExpect(jsonPath("$.data.examples[0].meaning_vi").value("Tôi học tiếng Trung."));
        mvc.perform(get(URL).with(user()).param("q", "测试词").param("status", "draft").param("hskLevel", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(1))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get(URL).with(user()).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).with(user()).param("status", "hidden")).andExpect(status().isBadRequest());
    }

    @Test void publicationControlsMobileReadsAndPreservesProgress() throws Exception {
        JsonNode v = create("测试词", "draft");
        String id = v.get("id").asText();
        int entry = jdbc.queryForObject("SELECT entry_number FROM hsk_vocabulary WHERE cms_id = CAST(? AS uuid)", Integer.class, id);
        String mobile = "/api/v1/hsk/levels/1/words/" + entry;
        mvc.perform(get(mobile).with(user())).andExpect(status().isNotFound());
        mvc.perform(patch(URL + "/" + id + "/status").with(user()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"live\",\"revision\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(get(mobile).with(user())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hanzi").value("测试词"));
        jdbc.update("""
                INSERT INTO user_vocabulary_progress
                    (user_id, syllabus, level, entry_number, status, due_at, last_reviewed_at)
                VALUES (?, '3.0-2025', 1, ?, 'LEARNING', now(), now())
                """, userId, entry);
        mvc.perform(patch(URL + "/" + id + "/status").with(user()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"draft\",\"revision\":2}"))
                .andExpect(status().isOk());
        mvc.perform(get(mobile).with(user())).andExpect(status().isNotFound());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM user_vocabulary_progress WHERE user_id = ? AND entry_number = ?",
                Integer.class, userId, entry));
        assertTrue(progress.existingWords("3.0-2025", java.util.List.of(
                new com.thanh.workhub.vocabulary.internal.persistence.HskProgressRepository.WordKey(1, entry))).isEmpty());
        assertEquals(300, queries.countWords(userId, "3.0-2025", 1, null));
        assertTrue(queries.findDueCards(userId, "3.0-2025", 1, java.time.Instant.now().plusSeconds(60), 100)
                .stream().noneMatch(card -> card.entryNumber() == entry));
        assertTrue(queries.findNewCards(userId, "3.0-2025", 1, 1000)
                .stream().noneMatch(card -> card.entryNumber() == entry));
        assertEquals(300, jdbc.queryForObject("SELECT count(*) FROM hsk_vocabulary WHERE level = 1 AND publish_status = 'live'", Integer.class));
    }

    @Test void rejectsDuplicateStaleRevisionAndChangingMobileKey() throws Exception {
        JsonNode v = create("测试词", "draft");
        mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(payload("测试词", "draft")))
                .andExpect(status().isConflict());
        var replacement = mapper.readTree(payload("测试词", "live"));
        ((com.fasterxml.jackson.databind.node.ObjectNode) replacement).put("revision", 1);
        String url = URL + "/" + v.get("id").asText();
        mvc.perform(put(url).with(user()).contentType(MediaType.APPLICATION_JSON).content(replacement.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(put(url).with(user()).contentType(MediaType.APPLICATION_JSON).content(replacement.toString()))
                .andExpect(status().isConflict());
        ((com.fasterxml.jackson.databind.node.ObjectNode) replacement).put("revision", 2).put("hsk_level", 2);
        mvc.perform(put(url).with(user()).contentType(MediaType.APPLICATION_JSON).content(replacement.toString()))
                .andExpect(status().isConflict());
    }

    @Test void validatesDraftAndPublishedContent() throws Exception {
        String draft = payload("测试词", "draft").replace("xué xí", "").replace("học tập", "");
        String body = mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(draft))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(body).path("data").path("id").asText();
        mvc.perform(patch(URL + "/" + id + "/status").with(user()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"live\",\"revision\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(payload("测试词二", "live").replace("xué xí", "xue2 xi2")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content(payload("测试词二", "draft").replace("https://example.com/audio.mp3", "javascript:alert(1)")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL).with(user()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test void editingSeedKeepsMobileIdentityAndExamples() throws Exception {
        String id = jdbc.queryForObject("SELECT cms_id::text FROM hsk_vocabulary WHERE level = 1 AND entry_number = 1", String.class);
        var response = mvc.perform(get(URL + "/" + id).with(user())).andReturn().getResponse().getContentAsString();
        var value = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(response).get("data");
        value.put("short_note", "Ghi chú CMS").put("order_in_level", 500);
        mvc.perform(put(URL + "/" + id).with(user()).contentType(MediaType.APPLICATION_JSON).content(value.toString()))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT entry_number FROM hsk_vocabulary WHERE cms_id = CAST(? AS uuid)", Integer.class, id));
        mvc.perform(get("/api/v1/hsk/levels/1/words/1").with(user()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hanzi").value("爱"));
    }
}
