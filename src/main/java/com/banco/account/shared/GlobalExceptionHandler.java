package com.banco.account.shared;

import com.banco.account.domain.account.exception.AccountLimitExceededException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.TimeoutException;

/**
 * Único punto de traducción de excepciones a respuestas HTTP del servicio.
 *
 * Con esto, ningún controller necesita try/catch y todos los servicios responden igual
 * ante el mismo tipo de fallo.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final String CORRELATION_HEADER = "X-Correlation-Id";

    @ExceptionHandler(BusinessException.class)
    public Mono<ResponseEntity<ApiError>> handleBusiness(BusinessException ex, ServerWebExchange exchange) {
        log.warn("Regla incumplida rule={} code={} msg={}", ex.getRule(), ex.getCode(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getCode(), "Regla de negocio incumplida",
                ex.getMessage(), ex.getRule(), null, exchange);
    }

    @ExceptionHandler(AccountLimitExceededException.class)
    public Mono<ResponseEntity<ApiError>> handleAccountLimit(AccountLimitExceededException ex,
                                                              ServerWebExchange exchange) {
        log.warn("Límite de productos alcanzado rule={} code={} msg={}",
                ex.getRule(), ex.getCode(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getCode(), "Límite de productos alcanzado",
                ex.getMessage(), ex.getRule(), null, exchange);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public Mono<ResponseEntity<ApiError>> handleNotFound(ResourceNotFoundException ex, ServerWebExchange exchange) {
        return build(HttpStatus.NOT_FOUND, "BNK-2000", "Recurso no encontrado",
                ex.getMessage(), null, null, exchange);
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<ApiError>> handleValidation(WebExchangeBindException ex, ServerWebExchange exchange) {
        List<ApiError.FieldError> fields = ex.getFieldErrors().stream()
                .map(f -> new ApiError.FieldError(f.getField(), f.getDefaultMessage()))
                .toList();
        return build(HttpStatus.BAD_REQUEST, "BNK-3000", "Error de validación",
                "Uno o más campos son inválidos", null, fields, exchange);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public Mono<ResponseEntity<ApiError>> handleDuplicate(DuplicateKeyException ex, ServerWebExchange exchange) {
        return build(HttpStatus.CONFLICT, "BNK-1010", "Recurso duplicado",
                "Ya existe un registro con esos datos", null, null, exchange);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public Mono<ResponseEntity<ApiError>> handleOptimistic(
            OptimisticLockingFailureException ex, ServerWebExchange exchange) {
        return build(HttpStatus.CONFLICT, "BNK-1011", "Conflicto de concurrencia",
                "El recurso fue modificado por otra operación, reintenta", null, null, exchange);
    }

    @ExceptionHandler(CallNotPermittedException.class)
    public Mono<ResponseEntity<ApiError>> handleCircuitOpen(CallNotPermittedException ex, ServerWebExchange exchange) {
        log.error("Circuit breaker abierto: {}", ex.getMessage());
        return build(HttpStatus.SERVICE_UNAVAILABLE, "BNK-5000", "Dependencia no disponible",
                "Un servicio requerido no está respondiendo, intenta más tarde", null, null, exchange);
    }

    @ExceptionHandler(DependencyUnavailableException.class)
    public Mono<ResponseEntity<ApiError>> handleDependency(DependencyUnavailableException ex,
                                                            ServerWebExchange exchange) {
        return build(HttpStatus.SERVICE_UNAVAILABLE, "BNK-5000", "Dependencia no disponible",
                ex.getMessage(), null, null, exchange);
    }

    @ExceptionHandler({TimeoutException.class, WebClientRequestException.class})
    public Mono<ResponseEntity<ApiError>> handleTimeout(Exception ex, ServerWebExchange exchange) {
        log.error("Timeout o fallo de red hacia una dependencia", ex);
        return build(HttpStatus.GATEWAY_TIMEOUT, "BNK-5001", "Tiempo de espera agotado",
                "Un servicio requerido tardó demasiado en responder", null, null, exchange);
    }

    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<ApiError>> handleUnexpected(Exception ex, ServerWebExchange exchange) {
        // El detalle completo va al log; al cliente solo un mensaje genérico.
        log.error("Error no controlado", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "BNK-9999", "Error interno",
                "Ocurrió un error inesperado", null, null, exchange);
    }

    private Mono<ResponseEntity<ApiError>> build(HttpStatus status, String code, String title,
                                                 String detail, String rule,
                                                 List<ApiError.FieldError> fields,
                                                 ServerWebExchange exchange) {
        String correlationId = exchange.getRequest().getHeaders().getFirst(CORRELATION_HEADER);
        ApiError body = ApiError.of(status.value(), code, title, detail)
                .instance(exchange.getRequest().getPath().value())
                .rule(rule)
                .correlationId(correlationId)
                .errors(fields)
                .build();
        return Mono.just(ResponseEntity.status(status).body(body));
    }
}
