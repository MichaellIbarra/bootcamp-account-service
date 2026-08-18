package com.banco.account.infrastructure.adapter.out.client;

import com.banco.account.application.account.port.out.CreditClientPort;
import com.banco.account.shared.DependencyUnavailableException;
import com.fasterxml.jackson.annotation.JsonAlias;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
public class CreditWebClientAdapter implements CreditClientPort {

    private final WebClient creditWebClient;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    @Override
    public Mono<Boolean> hasOverdueDebt(String customerId) {
        CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker("creditService");
        return creditWebClient.get()
                .uri("/api/v1/credits/customers/{customerId}/overdue", customerId)
                .retrieve()
                .bodyToMono(OverdueResponse.class)
                .timeout(Duration.ofSeconds(2))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .retryWhen(Retry.backoff(2, Duration.ofMillis(100)).filter(this::retryable))
                .map(response -> Boolean.TRUE.equals(response.hasOverdue()))
                // Fallback deliberately rejects opening: approving a product while debt status is unknown is unsafe.
                .onErrorMap(error -> isDependencyFailure(error)
                        ? new DependencyUnavailableException("credit-service", error) : error);
    }

    private boolean retryable(Throwable error) {
        return error instanceof WebClientRequestException || error instanceof TimeoutException
                || error instanceof CallNotPermittedException;
    }

    private boolean isDependencyFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof WebClientRequestException || current instanceof TimeoutException
                    || current instanceof CallNotPermittedException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record OverdueResponse(@JsonAlias({"hasOverdue", "overdue"}) Boolean hasOverdue) {
    }
}
