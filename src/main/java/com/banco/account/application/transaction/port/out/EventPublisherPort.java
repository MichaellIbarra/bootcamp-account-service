package com.banco.account.application.transaction.port.out;

import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.shared.DailyAverage;
import reactor.core.publisher.Mono;

public interface EventPublisherPort {
    Mono<Void> transactionRegistered(Transaction transaction);

    default Mono<Void> monthlyAverage(Account account, DailyAverage average) {
        return Mono.empty();
    }
}
