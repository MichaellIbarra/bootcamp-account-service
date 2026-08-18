package com.banco.account.domain.transaction.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record MovementResult(Transaction transaction, Transaction commission, BigDecimal balanceAfter) {
    public MovementResult {
        balanceAfter = (balanceAfter == null ? BigDecimal.ZERO : balanceAfter).setScale(2, RoundingMode.HALF_UP);
    }
}
