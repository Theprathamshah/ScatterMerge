package com.prathamcodes.scattermerge.service;

import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.dto.AggregationResponse;
import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.model.enums.ProviderStatus;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ResultAggregator {

    /**
     * Standardizes and aggregates data from various generic providers, computing overall latency stats.
     */
    public <T> AggregationResponse<T> aggregate(String jobId, AggregationRequest request, 
                                                List<ProviderResult<T>> providerResults, 
                                                long totalDurationMs) {
        
        String searchSummary = String.format("%s -> %s on %s", 
                request.origin(), request.destination(), request.departureDate());

        int totalProviders = providerResults.size();
        int successfulCount = 0;
        int fallbackCount = 0;

        for (ProviderResult<T> result : providerResults) {
            if (result.status() == ProviderStatus.SUCCESS) {
                successfulCount++;
            } else {
                fallbackCount++;
            }
        }

        return new AggregationResponse<>(
                jobId,
                searchSummary,
                totalDurationMs,
                totalProviders,
                successfulCount,
                fallbackCount,
                providerResults
        );
    }
}
