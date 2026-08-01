package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.util.HmacSecurityUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Slf4j
@Service
public class WebhookDispatcherService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public WebhookDispatcherService(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    /**
     * Dispatches aggregation payload asynchronously to the target webhook URL.
     * Computes HMAC-SHA256 signature and includes it as a header.
     */
    @Async("taskExecutor")
    public void dispatchWebhook(String webhookUrl, String secret, Object payload) {
        log.info("Starting async webhook dispatch to {}", webhookUrl);
        try {
            // 1. Serialize payload to JSON
            String jsonPayload = objectMapper.writeValueAsString(payload);

            // 2. Sign payload using HMAC SHA-256
            String signature = HmacSecurityUtil.calculateHmac(jsonPayload, secret);

            // 3. Build HTTP request
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(webhookUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("X-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                    .build();

            // 4. Send request
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("Webhook delivered successfully to {} (HTTP {})", webhookUrl, response.statusCode());
            } else {
                log.error("Webhook delivery failed to {} (HTTP {})", webhookUrl, response.statusCode());
            }

        } catch (Exception e) {
            log.error("Error during webhook dispatch to {}: {}", webhookUrl, e.getMessage(), e);
        }
    }
}
