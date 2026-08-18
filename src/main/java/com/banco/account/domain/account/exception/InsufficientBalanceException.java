package com.banco.account.domain.account.exception;

import com.banco.account.shared.BusinessException;

import java.math.BigDecimal;

public class InsufficientBalanceException extends BusinessException {

    public InsufficientBalanceException(String accountId, BigDecimal requested, BigDecimal available) {
        super("RN-19", "BNK-1002",
                "Saldo insuficiente: solicitado " + requested + ", disponible " + available);
    }
}
