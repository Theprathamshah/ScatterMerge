package com.prathamcodes.scattermerge.service;

import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.service.provider.FallbackProviderFactory;
import com.prathamcodes.scattermerge.service.provider.ProviderConnector;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
public class ScatterGatherEngine<T> {

    private final List<ProviderConnector<T>> connectors;
    private final FallbackProviderFactory fallbackFactory;
    private final ExecutorService virtualThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public ScatterGatherEngine(List<ProviderConnector<T>> connectors, FallbackProviderFactory fallbackFactory) {
        this.connectors = connectors;
        this.fallbackFactory = fallbackFactory;
    }

    /**
     * Dispatches requests concurrently with a 2-second timeout and fallback logic.
     */
    public List<ProviderResult<T>> execute(AggregationRequest request) {
        
        List<CompletableFuture<ProviderResult<T>>> futures = connectors.stream()
                .map(connector -> {
                    long startTime = System.currentTimeMillis();
                    
                    return CompletableFuture.supplyAsync(
                            () -> connector.fetchOffers(request), 
                            virtualThreadExecutor
                    )
                    .orTimeout(2, TimeUnit.SECONDS)
                    .exceptionally(ex -> {
                        long latency = System.currentTimeMillis() - startTime;
                        return fallbackFactory.createFallback(
                                connector.getProviderId(), 
                                connector.getProviderName(), 
                                ex, 
                                latency
                        );
                    });
                })
                .toList();

        CompletableFuture<Void> allOf = CompletableFuture.allOf(
                futures.toArray(new CompletableFuture[0])
        );

        allOf.join();

        return futures.stream()
                .map(CompletableFuture::join)
                .toList();
    }
}