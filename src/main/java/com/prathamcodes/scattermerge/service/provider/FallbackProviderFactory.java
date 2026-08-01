package com.prathamcodes.scattermerge.service.provider;

import com.prathamcodes.scattermerge.model.dto.ProviderResult;
import com.prathamcodes.scattermerge.model.enums.ProviderStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.concurrent.TimeoutException;

@Slf4j
@Component
public class FallbackProviderFactory {

    /**
     * Inspects the exception cause and constructs a safe, empty generic fallback payload.
     */
    public <T> ProviderResult<T> createFallback(String providerId, String providerName, 
                                                Throwable throwable, long latencyMs) {
        ProviderStatus status;
        String errorMessage;

        Throwable rootCause = throwable.getCause() != null ? throwable.getCause() : throwable;

        if (rootCause instanceof TimeoutException) {
            status = ProviderStatus.TIMEOUT;
            errorMessage = "Connection or read request timed out";
            log.warn("Timeout occurred on provider {} ({}). Returning empty fallback list.", providerName, providerId);
        } else {
            status = ProviderStatus.FAILED_FALLBACK;
            errorMessage = rootCause.getMessage() != null ? rootCause.getMessage() : "Unknown execution failure";
            log.error("Failure occurred on provider {} ({}): {}. Returning fallback.", providerName, providerId, errorMessage);
        }

        return new ProviderResult<>(
                providerId,
                providerName,
                status,
                latencyMs,
                Collections.emptyList(),
                errorMessage
        );
    }
}