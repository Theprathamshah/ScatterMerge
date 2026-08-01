package com.prathamcodes.scattermerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prathamcodes.scattermerge.entity.AggregationJob;
import com.prathamcodes.scattermerge.entity.ProviderResultEntity;
import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.dto.AggregationResponse;
import com.prathamcodes.scattermerge.model.dto.FlightOffer;
import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.model.enums.JobStatus;
import com.prathamcodes.scattermerge.repository.AggregationJobRepository;
import com.prathamcodes.scattermerge.repository.ProviderResultEntityRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class AggregationOrchestrator {

    private final AggregationJobRepository jobRepository;
    private final ProviderResultEntityRepository providerResultRepository;
    private final ScatterGatherEngine<FlightOffer> scatterGatherEngine;
    private final ResultAggregator resultAggregator;
    private final WebhookDispatcherService webhookDispatcher;
    private final ObjectMapper objectMapper;

    public AggregationOrchestrator(AggregationJobRepository jobRepository,
                                   ProviderResultEntityRepository providerResultRepository,
                                   ScatterGatherEngine<FlightOffer> scatterGatherEngine,
                                   ResultAggregator resultAggregator,
                                   WebhookDispatcherService webhookDispatcher,
                                   ObjectMapper objectMapper) {
        this.jobRepository = jobRepository;
        this.providerResultRepository = providerResultRepository;
        this.scatterGatherEngine = scatterGatherEngine;
        this.resultAggregator = resultAggregator;
        this.webhookDispatcher = webhookDispatcher;
        this.objectMapper = objectMapper;
    }

    /**
     * Initializes the aggregation job in the database and kicks off asynchronous processing.
     * Returns the jobId immediately.
     */
    @Transactional
    public String startAggregation(AggregationRequest request) {
        String jobId = UUID.randomUUID().toString();
        log.info("Initializing aggregation job {} for origin {} to destination {}", jobId, request.origin(), request.destination());

        AggregationJob job = new AggregationJob();
        job.setJobId(jobId);
        job.setStatus(JobStatus.PROCESSING);
        job.setOrigin(request.origin());
        job.setDestination(request.destination());
        job.setDepartureDate(request.departureDate());
        job.setWebhookUrl(request.webhookUrl());
        jobRepository.save(job);

        // Run the actual aggregation fanning-out asynchronously
        processAggregationAsync(jobId, request);

        return jobId;
    }

    /**
     * Executes the fanning out, gathers the results, updates job status, and fires webhook delivery.
     */
    @Async("taskExecutor")
    @Transactional
    public void processAggregationAsync(String jobId, AggregationRequest request) {
        log.info("Processing aggregation job {} asynchronously", jobId);
        long startTime = System.currentTimeMillis();

        try {
            // 1. Scatter-Gather: Execute concurrent calls to provider stubs
            List<ProviderResult<FlightOffer>> providerResults = scatterGatherEngine.execute(request);

            // 2. Persist individual provider results
            for (ProviderResult<FlightOffer> providerResult : providerResults) {
                ProviderResultEntity resultEntity = new ProviderResultEntity();
                resultEntity.setJobId(jobId);
                resultEntity.setProviderId(providerResult.providerId());
                resultEntity.setProviderName(providerResult.providerName());
                resultEntity.setStatus(providerResult.status());
                resultEntity.setLatencyMs(providerResult.latencyMs());
                resultEntity.setErrorMessage(providerResult.errorMessage());
                providerResultRepository.save(resultEntity);
            }

            // 3. Aggregate: Merge, compile stats, and format the response
            long duration = System.currentTimeMillis() - startTime;
            AggregationResponse<FlightOffer> aggregationResponse = resultAggregator.aggregate(
                    jobId, request, providerResults, duration
            );

            // 4. Update the AggregationJob record with success outcome
            AggregationJob job = jobRepository.findById(jobId)
                    .orElseThrow(() -> new IllegalStateException("Job not found: " + jobId));
            
            String resultsJson = objectMapper.writeValueAsString(aggregationResponse);
            job.setResultsJson(resultsJson);
            job.setStatus(JobStatus.COMPLETED);
            jobRepository.save(job);

            log.info("Successfully completed aggregation job {}. Triggering webhook delivery...", jobId);

            // 5. Trigger Webhook Delivery (runs on its own async thread)
            webhookDispatcher.dispatchWebhook(jobId, request.webhookUrl(), request.clientSecret(), aggregationResponse);

        } catch (Exception e) {
            log.error("Fatal error during processing of aggregation job {}: {}", jobId, e.getMessage(), e);
            
            // Mark job as FAILED
            try {
                AggregationJob job = jobRepository.findById(jobId).orElse(null);
                if (job != null) {
                    job.setStatus(JobStatus.FAILED);
                    jobRepository.save(job);
                }
            } catch (Exception dbEx) {
                log.error("Failed to mark job {} as FAILED in database: {}", jobId, dbEx.getMessage());
            }

            // Trigger failure webhook
            webhookDispatcher.dispatchWebhook(jobId, request.webhookUrl(), request.clientSecret(), 
                    new AggregationResponse<>(jobId, "Failure: " + e.getMessage(), 
                            System.currentTimeMillis() - startTime, 0, 0, 0, List.of())
            );
        }
    }
}
