package com.banco.account.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Idempotencia para operaciones que mueven dinero (RN-64).
 *
 * El problema que resuelve: la app móvil pierde la señal justo después de enviar un depósito,
 * reintenta, y el cliente termina con dos depósitos. Con la misma Idempotency-Key, el segundo
 * intento devuelve el resultado del primero en vez de ejecutar de nuevo.
 *
 * Uso:
 * <pre>
 * return idempotency.execute(key, customerId, TransactionResponse.class,
 *          () -> depositUseCase.execute(command));
 * </pre>
 *
 * Nota: Redis con SET NX es suficiente para el caso normal. Para garantía dura ante caídas,
 * combínalo con el índice único sparse sobre idempotencyKey en Mongo (ver referencia 05).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private static final String IN_PROGRESS = "__IN_PROGRESS__";

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    @Value("${spring.application.name}")
    private String serviceName;

    @Value("${banco.idempotency.ttl:24h}")
    private Duration ttl;

    public <T> Mono<T> execute(String idempotencyKey, String customerId, Class<T> type,
                               Mono<T> operation) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Mono.error(new BusinessException("BNK-1004",
                    "El header Idempotency-Key es obligatorio para esta operación"));
        }

        String key = "idem:%s:%s:%s".formatted(serviceName, customerId, idempotencyKey);

        return redis.opsForValue().setIfAbsent(key, IN_PROGRESS, ttl)
                .flatMap(acquired -> Boolean.TRUE.equals(acquired)
                        ? runAndStore(key, operation)
                        : returnPrevious(key, type));
    }

    private <T> Mono<T> runAndStore(String key, Mono<T> operation) {
        return operation
                .flatMap(result -> serialize(result)
                        .flatMap(json -> redis.opsForValue().set(key, json, ttl))
                        .thenReturn(result))
                // Si la operación falla, libera la llave para que el cliente pueda reintentar.
                .onErrorResume(error -> redis.delete(key).then(Mono.error(error)));
    }

    private <T> Mono<T> returnPrevious(String key, Class<T> type) {
        return redis.opsForValue().get(key)
                .flatMap(stored -> {
                    if (IN_PROGRESS.equals(stored)) {
                        return Mono.error(new BusinessException("BNK-1011",
                                "La operación con esa llave todavía está en curso"));
                    }
                    return deserialize(stored, type);
                });
    }

    private Mono<String> serialize(Object value) {
        return Mono.fromCallable(() -> objectMapper.writeValueAsString(value));
    }

    private <T> Mono<T> deserialize(String json, Class<T> type) {
        return Mono.fromCallable(() -> objectMapper.readValue(json, type));
    }
}
