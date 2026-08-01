package com.prathamcodes.scattermerge.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.prathamcodes.scattermerge.entity.AggregationJob;
import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.enums.JobStatus;
import com.prathamcodes.scattermerge.repository.AggregationJobRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import org.springframework.http.HttpStatus;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SystemAcceptanceTest {

    private static WireMockServer wireMockServer;

    @LocalServerPort
    private int port;

    @Autowired
    private HttpClient httpClient;

    @Autowired
    private AggregationJobRepository jobRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void startWireMock() {
        wireMockServer = new WireMockServer(9090);
        wireMockServer.start();
        WireMock.configureFor("localhost", 9090);
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMockServer != null) {
            wireMockServer.stop();
        }
    }

    @BeforeEach
    void resetMockServer() {
        wireMockServer.resetAll();
        jobRepository.deleteAll();
    }

    @Test
    @SuppressWarnings("unchecked")
    void testEndToEndAggregationSuccess() throws Exception {
        // Arrange stub endpoints on WireMock
        stubFor(get(urlPathEqualTo("/api/v1/skyhigh"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"flightNumber\": \"SH-101\", \"price\": 450.00}]")));

        stubFor(get(urlPathEqualTo("/api/v1/oceanic"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"flightNumber\": \"OA-815\", \"price\": 420.00}]")));

        stubFor(get(urlPathEqualTo("/api/v1/transglobal"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withFixedDelay(2500)
                        .withBody("[{\"flightNumber\": \"TG-202\", \"price\": 510.00}]")));

        stubFor(get(urlPathEqualTo("/api/v1/starflight"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"flightNumber\": \"SF-303\", \"price\": 460.00}]")));

        stubFor(get(urlPathEqualTo("/api/v1/falcon"))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withBody("Internal Server Error")));

        // Stub dummy Webhook receiver endpoint
        stubFor(post(urlPathEqualTo("/mock-webhook"))
                .willReturn(aResponse().withStatus(200)));

        // Act: Submit search query request
        AggregationRequest request = new AggregationRequest(
                "JFK", 
                "LHR", 
                "2026-09-01", 
                "http://localhost:9090/mock-webhook", 
                "client-secret"
        );

        String jsonRequest = objectMapper.writeValueAsString(request);

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/flights/search"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonRequest))
                .build();

        HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

        // Assert: Request accepted immediately and jobId returned
        assertEquals(HttpStatus.ACCEPTED.value(), response.statusCode());
        assertNotNull(response.body());
        
        Map<String, String> responseMap = objectMapper.readValue(response.body(), Map.class);
        String jobId = responseMap.get("jobId");
        assertNotNull(jobId);

        // Assert: Wait for asynchronous processing to complete
        await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AggregationJob job = jobRepository.findById(jobId).orElse(null);
            return job != null && job.getStatus() == JobStatus.COMPLETED;
        });

        // Assert: Verify database final state
        AggregationJob finalJob = jobRepository.findById(jobId).orElseThrow();
        assertEquals(JobStatus.COMPLETED, finalJob.getStatus());
        assertNotNull(finalJob.getResultsJson());

        // Assert: Verify that webhook callback was fired and signed with signature header
        verify(postRequestedFor(urlPathEqualTo("/mock-webhook"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withHeader("X-Signature", matching("[a-f0-9]{64}")));
    }
}
