package com.banco.account.domain.transaction.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/** Immutable movement. Corrections are new reverse movements (RN-26). */
public record Transaction(
        String id,
        String accountId,
        String customerId,
        TransactionType type,
        BigDecimal amount,
        String currency,
        BigDecimal balanceAfter,
        String description,
        String relatedTransactionId,
        String originService,
        String externalReference,
        Instant transactionDate,
        String idempotencyKey,
        TransactionStatus status) {

    public Transaction {
        amount = money(amount);
        balanceAfter = money(balanceAfter);
        status = status == null ? TransactionStatus.COMPLETED : status;
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
