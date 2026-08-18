package com.banco.account.application.account.port.out;

import reactor.core.publisher.Mono;

public interface CreditClientPort {
    Mono<Boolean> hasOverdueDebt(String customerId);
}
