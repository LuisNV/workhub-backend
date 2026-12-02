package com.thanh.workhub.platform.mail;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.thanh.workhub.platform.web.ApiException;
import com.thanh.workhub.platform.web.ErrorCode;

final class ResendEmailSender implements EmailSender {
    private static final Logger log = LoggerFactory.getLogger(ResendEmailSender.class);

    private final RestClient client;
    private final String from;

    ResendEmailSender(String apiKey, String fromAddress, String fromName) {
        this(createClient(apiKey), fromAddress, fromName);
    }

    ResendEmailSender(RestClient client, String fromAddress, String fromName) {
        this.client = client;
        this.from = fromName.isBlank() ? fromAddress : fromName + " <" + fromAddress + ">";
    }

    private static RestClient createClient(String apiKey) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder()
                .baseUrl("https://api.resend.com")
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBearerAuth(apiKey))
                .build();
    }

    @Override
    public void send(EmailMessage message) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("from", from);
        payload.put("to", List.of(message.to()));
        payload.put("subject", message.subject());
        payload.put("text", message.textBody());
        if (message.htmlBody() != null) {
            payload.put("html", message.htmlBody());
        }

        try {
            client.post()
                    .uri("/emails")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                        log.warn("Resend từ chối gửi email (HTTP {})", response.getStatusCode().value());
                        throw new ApiException(ErrorCode.MAIL_SEND_FAILED);
                    })
                    .toBodilessEntity();
        } catch (RestClientException exception) {
            log.warn("Không gửi được email qua Resend ({})", exception.getClass().getSimpleName());
            throw new ApiException(ErrorCode.MAIL_SEND_FAILED);
        }
    }
}
