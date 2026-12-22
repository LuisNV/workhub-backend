package com.thanh.workhub.review;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.jayway.jsonpath.JsonPath;

/** Tab Ôn tập trên Postgres thật, dùng user seed (id 1). */
@SpringBootTest(properties = {"app.jwt.secret-base64=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.cloudinary.enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Testcontainers
class ReviewDatabaseTest {
    private static final String LESSON = "11111111-1111-1111-1111-111111111111";

    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.update("delete from user_vocabulary_progress");
        jdbc.update("delete from user_word_mistakes");
        jdbc.update("delete from user_sentence_mistakes");
        jdbc.update("delete from listening_lessons");
        jdbc.update("""
                INSERT INTO listening_lessons (id, revision, content) VALUES (?::uuid, 1, ?::jsonb)
                """, LESSON, """
                {"title":"Hỏi giá","cover_text":"多少钱","topic":"Mua sắm","hsk_level":1,"cover_gradient":2,
                 "status":"live","video_url":"","video_source":"youtube","dictation_level":"hard",
                 "sentences":[{"id":"s1","start":0,"end":2,"text":"你好。","pinyin":"nǐ hǎo.","vi":"Chào."},
                              {"id":"s2","start":2,"end":4,"text":"多少钱？","pinyin":"duō shǎo qián?","vi":"Bao nhiêu tiền?"}]}
                """);
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"thanh.nguyen@example.com\",\"password\":\"Admin@123456\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        token = "Bearer " + JsonPath.read(body, "$.data.accessToken");
    }

    @Test
    void wrongAnswersGoToTheMistakeBookAndLeaveAfterThreeCorrect() throws Exception {
        review("""
                {"items":[{"level":1,"entryNumber":1,"result":"FORGOT","answer":"谢谢"},
                          {"level":1,"entryNumber":1,"result":"FORGOT"},
                          {"level":1,"entryNumber":2,"result":"FORGOT"}]}
                """);
        authed(get("/api/v1/review/mistakes/words")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].entryNumber").value(1))
            .andExpect(jsonPath("$.data[0].wrongCount").value(2))
            .andExpect(jsonPath("$.data[0].confusedWith").value("谢谢"))
            .andExpect(jsonPath("$.data[0].hanzi").value("爱"));

        for (int i = 0; i < 3; i++) {
            review("{\"items\":[{\"level\":1,\"entryNumber\":1,\"result\":\"REMEMBERED\"}]}");
        }
        authed(get("/api/v1/review/mistakes/words"))
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].entryNumber").value(2));
    }

    @Test
    void summaryCountsDueWordsWeakSentencesAndTheWeek() throws Exception {
        review("{\"items\":[{\"level\":1,\"entryNumber\":3,\"result\":\"FORGOT\"}]}");
        sentence("s2", "{\"score\":50,\"wrong_indexes\":[0,1]}").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.in_mistakes").value(true));

        authed(get("/api/v1/review/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.dueWords").value(1))
            .andExpect(jsonPath("$.data.dueLevel").value(1))
            .andExpect(jsonPath("$.data.weakSentences").value(1))
            .andExpect(jsonPath("$.data.wordMistakes").value(1))
            .andExpect(jsonPath("$.data.estimatedMinutes").value(1))
            .andExpect(jsonPath("$.data.streakDays").value(1))
            .andExpect(jsonPath("$.data.week.length()").value(7))
            .andExpect(jsonPath("$.data.forecast.length()").value(7))
            .andExpect(jsonPath("$.data.frequentMistakes[0].entryNumber").value(3));

        authed(get("/api/v1/review/mistakes/sentences"))
            .andExpect(jsonPath("$.data[0].sentenceId").value("s2"))
            .andExpect(jsonPath("$.data[0].sentenceIndex").value(2))
            .andExpect(jsonPath("$.data[0].text").value("多少钱？"))
            .andExpect(jsonPath("$.data[0].lessonTitle").value("Hỏi giá"))
            .andExpect(jsonPath("$.data[0].wrongIndexes[1]").value(1));

        // Chép lại đạt thì rời sổ.
        sentence("s2", "{\"score\":90}").andExpect(jsonPath("$.data.in_mistakes").value(false));
        authed(get("/api/v1/review/mistakes/sentences")).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void rejectsUnknownSentencesAndOutOfRangeIndexes() throws Exception {
        sentence("nope", "{\"score\":10}").andExpect(status().isBadRequest());
        sentence("s1", "{\"score\":10,\"wrong_indexes\":[9]}").andExpect(status().isBadRequest());
        sentence("s1", "{\"score\":101}").andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/review/summary")).andExpect(status().isUnauthorized());
    }

    private void review(String json) throws Exception {
        authed(post("/api/v1/hsk/reviews").contentType(MediaType.APPLICATION_JSON).content(json))
            .andExpect(status().isOk());
    }

    private ResultActions sentence(String sentenceId, String json) throws Exception {
        return authed(put("/api/v1/lessons/" + LESSON + "/sentences/" + sentenceId + "/result")
            .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions authed(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request.header("Authorization", token));
    }
}
