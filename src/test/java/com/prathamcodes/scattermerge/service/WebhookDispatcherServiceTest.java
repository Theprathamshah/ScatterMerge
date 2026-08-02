package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.entity.WebhookDeliveryLog;
import com.prathamcodes.scattermerge.repository.WebhookDeliveryLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WebhookDispatcherServiceTest {

    @Mock
    private HttpClient httpClient;

    @Mock
    private WebhookDeliveryLogRepository deliveryLogRepository;

    private ObjectMapper objectMapper;
    private WebhookDispatcherService webhookDispatcherService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        webhookDispatcherService = new WebhookDispatcherService(httpClient, objectMapper, deliveryLogRepository);
    }

    @Test
    void testDispatchWebhookSuccess() throws IOException, InterruptedException {
        String jobId = "job-123";
        String webhookUrl = "http://mock-receiver.com/webhook";
        String secret = "secret-key";
        Object payload = new TestPayload("ok");

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockResponse);

        webhookDispatcherService.dispatchWebhook(jobId, webhookUrl, secret, payload);

        // Verify HTTP call details
        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient, times(1)).send(requestCaptor.capture(), any());

        HttpRequest sentRequest = requestCaptor.getValue();
        assertEquals("POST", sentRequest.method());
        assertEquals(webhookUrl, sentRequest.uri().toString());
        assertTrue(sentRequest.headers().firstValue("X-Signature").isPresent());
        assertEquals("application/json", sentRequest.headers().firstValue("Content-Type").orElse(""));

        // Verify DB logging outcome
        ArgumentCaptor<WebhookDeliveryLog> logCaptor = ArgumentCaptor.forClass(WebhookDeliveryLog.class);
        verify(deliveryLogRepository, times(1)).save(logCaptor.capture());

        WebhookDeliveryLog savedLog = logCaptor.getValue();
        assertEquals(jobId, savedLog.getJobId());
        assertEquals(webhookUrl, savedLog.getWebhookUrl());
        assertEquals(200, savedLog.getStatusCode());
        assertTrue(savedLog.isSuccess());
        assertNull(savedLog.getErrorMessage());
        assertNotNull(savedLog.getAttemptTime());
        assertNotNull(savedLog.getDeliveryDurationMs());
    }

    @Test
    void testDispatchWebhookFailure() throws IOException, InterruptedException {
        String jobId = "job-456";
        String webhookUrl = "http://mock-receiver.com/webhook";
        String secret = "secret-key";
        Object payload = new TestPayload("fail");

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Connection timed out"));

        webhookDispatcherService.dispatchWebhook(jobId, webhookUrl, secret, payload);

        // Verify DB logging records failure
        ArgumentCaptor<WebhookDeliveryLog> logCaptor = ArgumentCaptor.forClass(WebhookDeliveryLog.class);
        verify(deliveryLogRepository, times(1)).save(logCaptor.capture());

        WebhookDeliveryLog savedLog = logCaptor.getValue();
        assertEquals(jobId, savedLog.getJobId());
        assertEquals(webhookUrl, savedLog.getWebhookUrl());
        assertNull(savedLog.getStatusCode());
        assertFalse(savedLog.isSuccess());
        assertEquals("Connection timed out", savedLog.getErrorMessage());
    }

    private record TestPayload(String status) {}
}
