package com.banco.account.infrastructure.adapter.out.client;

import com.banco.account.application.account.port.out.CustomerClientPort;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.shared.DependencyUnavailableException;
import com.banco.account.shared.ResourceNotFoundException;
import com.fasterxml.jackson.annotation.JsonAlias;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
public class CustomerWebClientAdapter implements CustomerClientPort {

    private final WebClient customerWebClient;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    @Override
    public Mono<CustomerSnapshot> findById(String customerId) {
        CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker("customerService");
        return customerWebClient.get()
                .uri("/api/v1/customers/{customerId}", customerId)
                .retrieve()
                .onStatus(status -> status.value() == 404,
                        response -> Mono.error(new ResourceNotFoundException("El cliente", customerId)))
                .onStatus(HttpStatusCode::isError, response -> response.createException().flatMap(Mono::error))
                .bodyToMono(CustomerResponse.class)
                .timeout(Duration.ofSeconds(2))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .retryWhen(Retry.backoff(2, Duration.ofMillis(100)).filter(this::retryable))
                .map(response -> new CustomerSnapshot(customerId,
                        enumValue(CustomerType.class, response.customerType(), CustomerType.PERSONAL),
                        enumValue(CustomerProfile.class, response.profile(), CustomerProfile.STANDARD)))
                .onErrorMap(error -> isDependencyFailure(error)
                        ? new DependencyUnavailableException("customer-service", error) : error);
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

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value, T fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private record CustomerResponse(@JsonAlias({"customerType", "type"}) String customerType,
                                    String profile) {
    }
}
