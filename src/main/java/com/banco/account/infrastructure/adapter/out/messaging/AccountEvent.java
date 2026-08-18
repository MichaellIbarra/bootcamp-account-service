package com.banco.account.infrastructure.adapter.out.messaging;

import com.banco.account.domain.transaction.model.Transaction;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountEvent(String eventId, String eventType, String accountId, String customerId,
                           String transactionId, String transactionType, BigDecimal amount,
                           BigDecimal balanceAfter, String currency, Instant occurredAt) {
    public static AccountEvent transactionRegistered(Transaction transaction) {
        return new AccountEvent(transaction.id(), "TransactionRegistered", transaction.accountId(),
                transaction.customerId(), transaction.id(), transaction.type().name(), transaction.amount(),
                transaction.balanceAfter(), transaction.currency(), transaction.transactionDate());
    }
}
