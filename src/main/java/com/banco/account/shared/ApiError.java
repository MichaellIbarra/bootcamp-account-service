package com.banco.account.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.time.Instant;
import java.util.List;

/**
 * Cuerpo de error estándar (RFC 7807 + campos propios).
 * Idéntico en los 11 microservicios: quien consume la API escribe el manejo de errores una vez.
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        String rule,
        String correlationId,
        Instant timestamp,
        List<FieldError> errors) {

    public record FieldError(String field, String message) {}

    public static ApiErrorBuilder of(int status, String code, String title, String detail) {
        return ApiError.builder()
                .type("https://api.banco.com/errors/" + code)
                .title(title)
                .status(status)
                .detail(detail)
                .code(code)
                .timestamp(Instant.now());
    }
}
