package com.banco.account.shared;

import lombok.Getter;

/**
 * Excepción para reglas de negocio incumplidas. Se traduce en HTTP 422.
 *
 * El campo {@code rule} lleva el ID del catálogo (RN-13, RN-19, ...) para poder rastrear
 * desde el log del incidente hasta el requerimiento sin adivinar.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final String rule;   // RN-13
    private final String code;   // BNK-1001

    public BusinessException(String rule, String code, String message) {
        super(message);
        this.rule = rule;
        this.code = code;
    }

    public BusinessException(String code, String message) {
        this(null, code, message);
    }
}
