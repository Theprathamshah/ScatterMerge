package com.prathamcodes.scattermerge.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.repository.AggregationJobRepository;
import com.prathamcodes.scattermerge.service.AggregationOrchestrator;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/flights")
public class AggregationController {

    private final AggregationOrchestrator orchestrator;
    private final AggregationJobRepository jobRepository;
    private final ObjectMapper objectMapper;

    public AggregationController(AggregationOrchestrator orchestrator,
                                 AggregationJobRepository jobRepository,
                                 ObjectMapper objectMapper) {
        this.orchestrator = orchestrator;
        this.jobRepository = jobRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * POST /api/v1/flights/search
     * Ingests query request parameters, initiates async aggregation fanning-out,
     * and returns the generated job ID.
     */
    @PostMapping("/search")
    public ResponseEntity<Map<String, String>> search(@Valid @RequestBody AggregationRequest request) {
        String jobId = orchestrator.startAggregation(request);
        return ResponseEntity.accepted().body(Map.of("jobId", jobId));
    }

    /**
     * GET /api/v1/flights/jobs/{jobId}
     * Retrieves the current execution details and results of an aggregation job.
     */
    @GetMapping("/jobs/{jobId}")
    public ResponseEntity<?> getJobStatus(@PathVariable String jobId) {
        return jobRepository.findById(jobId)
                .map(job -> {
                    try {
                        Object results = null;
                        if (job.getResultsJson() != null) {
                            results = objectMapper.readValue(job.getResultsJson(), Object.class);
                        }
                        return ResponseEntity.ok(Map.of(
                                "jobId", job.getJobId(),
                                "status", job.getStatus(),
                                "origin", job.getOrigin(),
                                "destination", job.getDestination(),
                                "departureDate", job.getDepartureDate(),
                                "results", results != null ? results : Map.of(),
                                "createdAt", job.getCreatedAt() != null ? job.getCreatedAt().toString() : "",
                                "updatedAt", job.getUpdatedAt() != null ? job.getUpdatedAt().toString() : ""
                        ));
                    } catch (JsonProcessingException e) {
                        return ResponseEntity.internalServerError().body("Failed to parse job results payload");
                    }
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
