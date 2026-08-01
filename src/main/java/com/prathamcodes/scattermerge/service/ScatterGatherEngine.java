package com.prathamcodes.scattermerge.service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.stereotype.Service;

import com.prathamcodes.scattermerge.model.dto.AggregationRequest;
import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.service.provider.ProviderConnector;

@Service
public class ScatterGatherEngine<T> {

    private final List<ProviderConnector<T>> connectors;
    
    private final ExecutorService virtualThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public ScatterGatherEngine(List<ProviderConnector<T>> connectors) {
        this.connectors = connectors;
    }

    public List<ProviderResult<T>> execute(AggregationRequest request) {
        List<CompletableFuture<ProviderResult<T>>> futures = connectors.stream()
                .map(connector -> CompletableFuture.supplyAsync(
                        () -> connector.fetchOffers(request), 
                        virtualThreadExecutor
                ))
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