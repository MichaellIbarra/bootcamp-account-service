package com.banco.account.application.transaction.port.out;

import reactor.core.publisher.Mono;

import java.math.BigDecimal;

public interface AccountClientPort {

    record DebitCommand(String accountId, BigDecimal amount, String currency,
                        String idempotencyKey, String description) {
    }

    record CreditCommand(String accountId, BigDecimal amount, String currency,
                         String idempotencyKey, String description) {
    }

    Mono<String> debit(DebitCommand command);
    Mono<String> credit(CreditCommand command);
}
