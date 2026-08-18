package com.banco.account.application.transaction.usecase;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.in.TransactionUseCase;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.exception.AccountNotFoundException;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.MovementResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.domain.transaction.model.TransferResult;
import com.banco.account.shared.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;

/** Executes the two account-side entries for an internal transfer. */
@Slf4j
@Service
@RequiredArgsConstructor
public class TransferService implements TransactionUseCase {

    private final AccountRepositoryPort accountRepository;
    private final TransactionRepositoryPort transactionRepository;
    private final DailyBalanceRepositoryPort dailyBalanceRepository;
    private final EventPublisherPort eventPublisher;

    @Override
    public Mono<TransferResult> executeTransfer(TransferCommand command) {
        return Mono.defer(() -> {
            validate(command);
            return transactionRepository.findByIdempotencyKey(command.idempotencyKey())
                    .flatMap(source -> transactionRepository.findByIdempotencyKey(command.idempotencyKey() + ":target")
                            .map(target -> new TransferResult(source, target, null)))
                    .switchIfEmpty(Mono.defer(() -> loadAccountsAndTransfer(command)));
        });
    }

    private Mono<TransferResult> loadAccountsAndTransfer(TransferCommand command) {
        return accountRepository.findById(command.sourceAccountId())
                .switchIfEmpty(Mono.error(new AccountNotFoundException(command.sourceAccountId())))
                .zipWith(accountRepository.findById(command.targetAccountId())
                        .switchIfEmpty(Mono.error(new AccountNotFoundException(command.targetAccountId()))))
                .flatMap(pair -> {
                    Account source = pair.getT1();
                    Account target = pair.getT2();
                    if (source.id().equals(target.id())) {
                        return Mono.error(new BusinessException("RN-82", "BNK-1004",
                                "La cuenta origen y destino no pueden ser la misma"));
                    }
                    if (source.status() != AccountStatus.ACTIVE || target.status() != AccountStatus.ACTIVE) {
                        return Mono.error(new BusinessException(
                                "RN-84", "BNK-1008", "Ambas cuentas deben estar activas"));
                    }
                    if (!source.currency().equals(command.currency())
                            || !target.currency().equals(command.currency())) {
                        return Mono.error(new BusinessException("RN-84", "BNK-1009", "La moneda no coincide"));
                    }
                    return debitAndCredit(source, target, command);
                });
    }

    private Mono<TransferResult> debitAndCredit(Account source, Account target, TransferCommand command) {
        BigDecimal amount = money(command.amount());
        String period = YearMonth.from(Instant.now().atZone(ZoneOffset.UTC)).toString();
        return accountRepository.applyBalanceChange(source.id(), amount.negate(), amount, period,
                        !period.equals(source.monthlyMovementPeriod()))
                .switchIfEmpty(Mono.error(new BusinessException("RN-19", "BNK-1002", "Saldo insuficiente")))
                .flatMap(updatedSource -> accountRepository.applyBalanceChange(target.id(), amount, BigDecimal.ZERO,
                                period, !period.equals(target.monthlyMovementPeriod()))
                        .switchIfEmpty(Mono.error(new BusinessException("RN-84", "BNK-1011",
                                "No se pudo acreditar la cuenta destino")))
                        .onErrorResume(error -> compensateSourceOnly(source, amount, error))
                        .flatMap(updatedTarget -> saveEntries(updatedSource, updatedTarget, command, amount)
                                .onErrorResume(error -> compensate(source, target, amount, error))));
    }

    private Mono<TransferResult> saveEntries(
            Account source, Account target, TransferCommand command, BigDecimal amount) {
        Transaction sourceTx = new Transaction(UUID.randomUUID().toString(), source.id(), source.customerId(),
                TransactionType.TRANSFERENCIA_ENVIADA, amount, source.currency(), source.balance(),
                command.description(), null, "transfer-service", command.transferId(), Instant.now(),
                command.idempotencyKey(), TransactionStatus.COMPLETED);
        Transaction targetTx = new Transaction(UUID.randomUUID().toString(), target.id(), target.customerId(),
                TransactionType.TRANSFERENCIA_RECIBIDA, amount, target.currency(), target.balance(),
                command.description(), sourceTx.id(), "transfer-service", command.transferId(), Instant.now(),
                command.idempotencyKey() + ":target", TransactionStatus.COMPLETED);
        return transactionRepository.save(sourceTx)
                .flatMap(savedSource -> transactionRepository.save(targetTx)
                        .flatMap(savedTarget -> publish(savedSource).then(publish(savedTarget))
                                .then(dailyBalanceRepository.upsert(source))
                                .then(dailyBalanceRepository.upsert(target))
                                .thenReturn(new TransferResult(savedSource, savedTarget, null))));
    }

    private Mono<TransferResult> compensate(Account source, Account target, BigDecimal amount, Throwable error) {
        return accountRepository.restoreBalance(source.id(), amount)
                .then(accountRepository.restoreBalance(target.id(), amount.negate()))
                .onErrorResume(compensationError -> {
                    log.error("Fallo compensando transferencia source={} target={}",
                            source.id(), target.id(), compensationError);
                    return Mono.empty();
                })
                .then(Mono.error(error));
    }

    private Mono<Account> compensateSourceOnly(Account source, BigDecimal amount, Throwable error) {
        return accountRepository.restoreBalance(source.id(), amount)
                .onErrorResume(compensationError -> {
                    log.error("Fallo compensando débito source={}", source.id(), compensationError);
                    return Mono.empty();
                })
                .then(Mono.error(error));
    }

    private Mono<Void> publish(Transaction transaction) {
        return eventPublisher.transactionRegistered(transaction)
                .onErrorResume(error -> {
                    log.error("No se pudo publicar transferencia transactionId={}", transaction.id(), error);
                    return Mono.empty();
                });
    }

    @Override public Mono<MovementResult> deposit(TransactionUseCase.MovementCommand command) {
        return Mono.error(new UnsupportedOperationException("TransferService no procesa depósitos"));
    }
    @Override public Mono<MovementResult> withdraw(TransactionUseCase.MovementCommand command) {
        return Mono.error(new UnsupportedOperationException("TransferService no procesa retiros"));
    }
    @Override public Mono<MovementResult> debit(TransactionUseCase.MovementCommand command) {
        return Mono.error(new UnsupportedOperationException("TransferService no procesa débitos"));
    }
    @Override public Mono<MovementResult> credit(TransactionUseCase.MovementCommand command) {
        return Mono.error(new UnsupportedOperationException("TransferService no procesa créditos"));
    }
    @Override
    public Mono<PageResult<Transaction>> list(String accountId, Instant from, Instant to, int page, int size) {
        return transactionRepository.findPage(accountId, from, to, page, size);
    }
    @Override public Flux<Transaction> last(String accountId, int limit) {
        return transactionRepository.findLast(accountId, limit);
    }
    @Override public Mono<PageResult<CommissionReportItem>> commissions(String customerId, Instant from, Instant to,
                                                                         int page, int size) {
        return transactionRepository.commissionPage(customerId, from, to, page, size);
    }

    private static void validate(TransferCommand command) {
        if (command == null || blank(command.sourceAccountId()) || blank(command.targetAccountId())
                || blank(command.currency()) || blank(command.idempotencyKey())) {
            throw new BusinessException("BNK-3000", "Los datos de transferencia son obligatorios");
        }
        if (command.amount() == null || money(command.amount()).signum() <= 0) {
            throw new BusinessException("RN-83", "BNK-3001", "El monto debe ser mayor que cero");
        }
    }

    private static BigDecimal money(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
