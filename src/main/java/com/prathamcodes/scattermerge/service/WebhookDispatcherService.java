package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.entity.WebhookDeliveryLog;
import com.prathamcodes.scattermerge.repository.WebhookDeliveryLogRepository;
import com.prathamcodes.scattermerge.util.HmacSecurityUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;

@Slf4j
@Service
public class WebhookDispatcherService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final WebhookDeliveryLogRepository deliveryLogRepository;

    public WebhookDispatcherService(HttpClient httpClient, ObjectMapper objectMapper,
                                    WebhookDeliveryLogRepository deliveryLogRepository) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.deliveryLogRepository = deliveryLogRepository;
    }

    /**
     * Dispatches aggregation payload asynchronously to the target webhook URL
     * and persists the attempt details in the database.
     */
    @Async("taskExecutor")
    public void dispatchWebhook(String jobId, String webhookUrl, String secret, Object payload) {
        log.info("Starting async webhook dispatch to {} for job {}", webhookUrl, jobId);
        
        WebhookDeliveryLog deliveryLog = new WebhookDeliveryLog();
        deliveryLog.setJobId(jobId);
        deliveryLog.setWebhookUrl(webhookUrl);
        deliveryLog.setAttemptTime(LocalDateTime.now());
        
        long startTime = System.currentTimeMillis();
        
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
            
            long duration = System.currentTimeMillis() - startTime;
            deliveryLog.setDeliveryDurationMs(duration);
            deliveryLog.setStatusCode(response.statusCode());

            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("Webhook delivered successfully to {} (HTTP {})", webhookUrl, response.statusCode());
                deliveryLog.setSuccess(true);
            } else {
                log.error("Webhook delivery failed to {} (HTTP {})", webhookUrl, response.statusCode());
                deliveryLog.setSuccess(false);
                deliveryLog.setErrorMessage("HTTP Error Status: " + response.statusCode());
            }

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            log.error("Error during webhook dispatch to {}: {}", webhookUrl, e.getMessage(), e);
            
            deliveryLog.setDeliveryDurationMs(duration);
            deliveryLog.setSuccess(false);
            deliveryLog.setErrorMessage(e.getMessage());
        } finally {
            // Persist the log inside database
            try {
                deliveryLogRepository.save(deliveryLog);
                log.info("Persisted webhook delivery log in database for job {}", jobId);
            } catch (Exception dbEx) {
                log.error("Failed to save webhook delivery log to database for job {}: {}", jobId, dbEx.getMessage(), dbEx);
            }
        }
    }
}
