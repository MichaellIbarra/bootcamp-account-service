package com.banco.account.application.transaction.port.out;

import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.Transaction;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;

public interface TransactionRepositoryPort {
    Mono<Transaction> save(Transaction transaction);
    Mono<Transaction> findByIdempotencyKey(String idempotencyKey);
    Mono<PageResult<Transaction>> findPage(String accountId, Instant from, Instant to, int page, int size);
    Flux<Transaction> findLast(String accountId, int limit);
    Mono<PageResult<CommissionReportItem>> commissionPage(String customerId, Instant from, Instant to,
                                                          int page, int size);
}
