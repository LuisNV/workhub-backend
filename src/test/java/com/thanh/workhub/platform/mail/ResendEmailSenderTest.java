package com.thanh.workhub.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.platform.web.ErrorCode;

class ResendEmailSenderTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com")
            .defaultHeaders(headers -> headers.setBearerAuth("test-key"));
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final EmailSender sender = new ResendEmailSender(builder.build(), "otp@example.com", "TingTing");

    @Test
    void sendsTextAndHtmlToResend() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.from").value("TingTing <otp@example.com>"))
                .andExpect(jsonPath("$.to[0]").value("learner@example.com"))
                .andExpect(jsonPath("$.subject").value("Mã xác minh"))
                .andExpect(jsonPath("$.text").value("Mã 123456"))
                .andExpect(jsonPath("$.html").value("<p>Mã 123456</p>"))
                .andRespond(withSuccess());

        sender.send(new EmailMessage("learner@example.com", "Mã xác minh", "Mã 123456", "<p>Mã 123456</p>"));

        server.verify();
    }

    @Test
    void reportsProviderRejectionViaExistingMailError() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(jsonPath("$.html").doesNotExist())
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> sender.send(new EmailMessage("learner@example.com", "OTP", "123456", null)))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.MAIL_SEND_FAILED));

        server.verify();
    }
}
