package com.banco.account.application.account.port.out;

import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.shared.DailyAverage;
import reactor.core.publisher.Mono;

public interface DailyBalanceRepositoryPort {
    Mono<Void> upsert(Account account);
    Mono<DailyAverage> average(String accountId, String month, String currency);
}
