package com.banco.account.application.transaction.port.in;

import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.MovementResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.domain.transaction.model.TransferResult;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;

public interface TransactionUseCase {
    Mono<MovementResult> deposit(MovementCommand command);
    Mono<MovementResult> withdraw(MovementCommand command);
    Mono<MovementResult> debit(MovementCommand command);
    Mono<MovementResult> credit(MovementCommand command);
    Mono<TransferResult> executeTransfer(TransferCommand command);
    Mono<PageResult<Transaction>> list(String accountId, Instant from, Instant to, int page, int size);
    Flux<Transaction> last(String accountId, int limit);
    Mono<PageResult<CommissionReportItem>> commissions(String customerId, Instant from, Instant to, int page, int size);

    record MovementCommand(String accountId, BigDecimal amount, String currency, TransactionType type,
                           String originService, String externalReference, String description,
                           String idempotencyKey) {
    }

    record TransferCommand(String sourceAccountId, String targetAccountId, BigDecimal amount, String currency,
                           String transferId, String description, String idempotencyKey) {
    }
}
