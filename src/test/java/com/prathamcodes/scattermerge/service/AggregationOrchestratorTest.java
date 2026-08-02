package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.entity.AggregationJob;
import com.prathamcodes.scattermerge.entity.ProviderResultEntity;
import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.dto.AggregationResponse;
import com.prathamcodes.scattermerge.model.dto.FlightOffer;
import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.model.enums.JobStatus;
import com.prathamcodes.scattermerge.model.enums.ProviderStatus;
import com.prathamcodes.scattermerge.repository.AggregationJobRepository;
import com.prathamcodes.scattermerge.repository.ProviderResultEntityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AggregationOrchestratorTest {

    @Mock
    private AggregationJobRepository jobRepository;
    @Mock
    private ProviderResultEntityRepository providerResultRepository;
    @Mock
    private ScatterGatherEngine<FlightOffer> scatterGatherEngine;
    @Mock
    private ResultAggregator resultAggregator;
    @Mock
    private WebhookDispatcherService webhookDispatcher;

    private ObjectMapper objectMapper;
    private AggregationOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        orchestrator = new AggregationOrchestrator(
                jobRepository,
                providerResultRepository,
                scatterGatherEngine,
                resultAggregator,
                webhookDispatcher,
                objectMapper
        );
    }

    @Test
    void testStartAggregation() {
        AggregationRequest request = new AggregationRequest("JFK", "LHR", "2026-09-01", "http://callback.com", "secret");

        String jobId = orchestrator.startAggregation(request);

        assertNotNull(jobId);
        ArgumentCaptor<AggregationJob> jobCaptor = ArgumentCaptor.forClass(AggregationJob.class);
        verify(jobRepository, times(1)).save(jobCaptor.capture());

        AggregationJob savedJob = jobCaptor.getValue();
        assertEquals(jobId, savedJob.getJobId());
        assertEquals(JobStatus.PROCESSING, savedJob.getStatus());
        assertEquals("JFK", savedJob.getOrigin());
        assertEquals("LHR", savedJob.getDestination());
        assertEquals("2026-09-01", savedJob.getDepartureDate());
        assertEquals("http://callback.com", savedJob.getWebhookUrl());
    }

    @Test
    void testProcessAggregationAsyncSuccess() throws IOException {
        String jobId = "job-abc";
        AggregationRequest request = new AggregationRequest("JFK", "LHR", "2026-09-01", "http://callback.com", "secret");

        ProviderResult<FlightOffer> mockProviderResult = new ProviderResult<>(
                "skyhigh", "SkyHigh", ProviderStatus.SUCCESS, 120L, Collections.emptyList(), null
        );
        when(scatterGatherEngine.execute(request)).thenReturn(List.of(mockProviderResult));

        AggregationResponse<FlightOffer> mockAggregatedResponse = new AggregationResponse<>(
                jobId, "JFK -> LHR", 150L, 1, 1, 0, List.of(mockProviderResult)
        );
        when(resultAggregator.<FlightOffer>aggregate(eq(jobId), eq(request), any(), anyLong()))
                .thenReturn(mockAggregatedResponse);

        AggregationJob mockJob = new AggregationJob();
        mockJob.setJobId(jobId);
        mockJob.setStatus(JobStatus.PROCESSING);
        when(jobRepository.findById(jobId)).thenReturn(Optional.of(mockJob));

        orchestrator.processAggregationAsync(jobId, request);

        // Verify provider results saved
        ArgumentCaptor<ProviderResultEntity> providerCaptor = ArgumentCaptor.forClass(ProviderResultEntity.class);
        verify(providerResultRepository, times(1)).save(providerCaptor.capture());
        ProviderResultEntity savedResultEntity = providerCaptor.getValue();
        assertEquals("skyhigh", savedResultEntity.getProviderId());
        assertEquals(ProviderStatus.SUCCESS, savedResultEntity.getStatus());

        // Verify aggregation job updated to completed
        ArgumentCaptor<AggregationJob> jobCaptor = ArgumentCaptor.forClass(AggregationJob.class);
        verify(jobRepository, times(1)).save(jobCaptor.capture());
        AggregationJob updatedJob = jobCaptor.getValue();
        assertEquals(JobStatus.COMPLETED, updatedJob.getStatus());
        assertNotNull(updatedJob.getResultsJson());

        // Verify webhook dispatched
        verify(webhookDispatcher, times(1)).dispatchWebhook(
                eq(jobId), eq(request.webhookUrl()), eq(request.clientSecret()), eq(mockAggregatedResponse)
        );
    }
}
