package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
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

    private ObjectMapper objectMapper;
    private WebhookDispatcherService webhookDispatcherService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        webhookDispatcherService = new WebhookDispatcherService(httpClient, objectMapper);
    }

    @Test
    void testDispatchWebhookSuccess() throws IOException, InterruptedException {
        String webhookUrl = "http://mock-receiver.com/webhook";
        String secret = "secret-key";
        Object payload = new TestPayload("ok");

        HttpResponse<String> mockResponse = mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockResponse);

        webhookDispatcherService.dispatchWebhook(webhookUrl, secret, payload);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient, times(1)).send(requestCaptor.capture(), any());

        HttpRequest sentRequest = requestCaptor.getValue();
        assertEquals("POST", sentRequest.method());
        assertEquals(webhookUrl, sentRequest.uri().toString());
        assertTrue(sentRequest.headers().firstValue("X-Signature").isPresent());
        assertEquals("application/json", sentRequest.headers().firstValue("Content-Type").orElse(""));
    }

    private record TestPayload(String status) {}
}
