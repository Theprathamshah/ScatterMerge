package com.prathamcodes.scattermerge.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.entity.AggregationJob;
import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.enums.JobStatus;
import com.prathamcodes.scattermerge.repository.AggregationJobRepository;
import com.prathamcodes.scattermerge.service.AggregationOrchestrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AggregationControllerTest {

    @Mock
    private AggregationOrchestrator orchestrator;

    @Mock
    private AggregationJobRepository jobRepository;

    private ObjectMapper objectMapper;
    private AggregationController controller;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        controller = new AggregationController(orchestrator, jobRepository, objectMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void testSearchAccepted() {
        // Arrange
        AggregationRequest request = new AggregationRequest("JFK", "LHR", "2026-09-01", "http://callback.com", "secret");
        when(orchestrator.startAggregation(any(AggregationRequest.class))).thenReturn("job-abc-123");

        // Act
        ResponseEntity<Map<String, String>> response = controller.search(request);

        // Assert
        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("job-abc-123", response.getBody().get("jobId"));
        verify(orchestrator, times(1)).startAggregation(request);
    }

    @Test
    @SuppressWarnings("unchecked")
    void testGetJobStatusSuccess() throws JsonProcessingException {
        // Arrange
        String jobId = "job-xyz";
        AggregationJob job = new AggregationJob();
        job.setJobId(jobId);
        job.setStatus(JobStatus.COMPLETED);
        job.setOrigin("JFK");
        job.setDestination("LHR");
        job.setDepartureDate("2026-09-01");
        job.setWebhookUrl("http://callback.com");
        job.setResultsJson("{\"status\":\"success\"}");

        when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));

        // Act
        ResponseEntity<?> response = controller.getJobStatus(jobId);

        // Assert
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertEquals(jobId, body.get("jobId"));
        assertEquals(JobStatus.COMPLETED, body.get("status"));
        
        Map<String, Object> results = (Map<String, Object>) body.get("results");
        assertEquals("success", results.get("status"));
    }

    @Test
    void testGetJobStatusNotFound() {
        // Arrange
        when(jobRepository.findById("non-existent")).thenReturn(Optional.empty());

        // Act
        ResponseEntity<?> response = controller.getJobStatus("non-existent");

        // Assert
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }
}
