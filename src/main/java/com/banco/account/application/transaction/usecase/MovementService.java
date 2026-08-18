package com.banco.account.application.transaction.usecase;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.in.TransactionUseCase;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.exception.AccountNotFoundException;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.transaction.model.MovementResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.infrastructure.config.ProductRulesProperties;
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
import java.time.ZonedDateTime;
import java.util.UUID;

/** Applies deposits and debits while keeping the account balance authoritative. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MovementService implements TransactionUseCase {

    private final AccountRepositoryPort accountRepository;
    private final TransactionRepositoryPort transactionRepository;
    private final DailyBalanceRepositoryPort dailyBalanceRepository;
    private final EventPublisherPort eventPublisher;
    private final ProductRulesProperties rules;

    @Override
    public Mono<MovementResult> deposit(MovementCommand command) {
        return apply(command, false);
    }

    @Override
    public Mono<MovementResult> withdraw(MovementCommand command) {
        return apply(command, true);
    }

    @Override
    public Mono<MovementResult> debit(MovementCommand command) {
        return apply(command, true);
    }

    @Override
    public Mono<MovementResult> credit(MovementCommand command) {
        return apply(command, false);
    }

    private Mono<MovementResult> apply(MovementCommand command, boolean debit) {
        return Mono.defer(() -> {
            validateCommand(command);
            return transactionRepository.findByIdempotencyKey(command.idempotencyKey())
                    .map(existing -> new MovementResult(existing, null, existing.balanceAfter()))
                    .switchIfEmpty(Mono.defer(() -> accountRepository.findById(command.accountId())
                            .switchIfEmpty(Mono.error(new AccountNotFoundException(command.accountId())))
                            .flatMap(account -> plan(account, command, debit))
                            .flatMap(plan -> persist(plan, command))));
        });
    }

    private Mono<MovementPlan> plan(Account account, MovementCommand command, boolean debit) {
        if (account.status() != AccountStatus.ACTIVE) {
            return Mono.error(new BusinessException("RN-20", "BNK-1008", "La cuenta no está activa"));
        }
        if (!account.currency().equals(command.currency())) {
            return Mono.error(new BusinessException("RN-20", "BNK-1009", "La moneda de la cuenta no coincide"));
        }
        Instant now = Instant.now();
        YearMonth currentPeriod = YearMonth.from(now.atZone(ZoneOffset.UTC));
        int count = currentPeriod.toString().equals(account.monthlyMovementPeriod())
                ? account.monthlyMovementCount() : 0;
        if (account.accountType().name().equals("PLAZO_FIJO")) {
            int day = ZonedDateTime.now(ZoneOffset.UTC).getDayOfMonth();
            if (account.movementDayOfMonth() == null || day != account.movementDayOfMonth()) {
                return Mono.error(new BusinessException("RN-18", "BNK-1002",
                        "El movimiento de PLAZO_FIJO solo se permite en el día configurado"));
            }
            if (count >= 1) {
                return Mono.error(new BusinessException("RN-18", "BNK-1002",
                        "PLAZO_FIJO permite un único movimiento por periodo"));
            }
        }

        ProductRulesProperties.AccountRule productRule = rules.forAccount(account.accountType());
        BigDecimal commission = count >= account.freeMovements()
                ? money(productRule.getCommissionPerExtraMovement()) : BigDecimal.ZERO.setScale(2);
        BigDecimal delta = debit
                ? money(command.amount()).negate().subtract(commission)
                : money(command.amount()).subtract(commission);
        BigDecimal minimum = debit ? money(command.amount()).add(commission) : BigDecimal.ZERO;
        if (account.balance().add(delta).compareTo(BigDecimal.ZERO) < 0) {
            return Mono.error(new BusinessException("RN-19", "BNK-1002", "Saldo insuficiente"));
        }
        return Mono.just(new MovementPlan(account, delta, minimum, commission,
                currentPeriod.toString(), !currentPeriod.toString().equals(account.monthlyMovementPeriod())));
    }

    private Mono<MovementResult> persist(MovementPlan plan, MovementCommand command) {
        return accountRepository.applyBalanceChange(command.accountId(), plan.delta, plan.minimumBalance,
                        plan.period, plan.newPeriod)
                .switchIfEmpty(Mono.error(new BusinessException("RN-19", "BNK-1002", "Saldo insuficiente")))
                .flatMap(updated -> {
                    String transactionId = UUID.randomUUID().toString();
                    Transaction primary = new Transaction(transactionId, updated.id(), updated.customerId(),
                            command.type(), money(command.amount()), updated.currency(), updated.balance(),
                            command.description(), null, command.originService(), command.externalReference(),
                            Instant.now(), command.idempotencyKey(), TransactionStatus.COMPLETED);
                    return saveAndPublish(primary)
                            .flatMap(savedPrimary -> saveCommissionIfNeeded(updated, savedPrimary, plan, command)
                                    .map(commission -> new MovementResult(savedPrimary, commission, updated.balance()))
                                     .switchIfEmpty(Mono.just(
                                             new MovementResult(savedPrimary, null, updated.balance()))))
                            .flatMap(result -> dailyBalanceRepository.upsert(updated)
                                    .onErrorResume(error -> {
                                         log.warn("No se pudo actualizar snapshot diario accountId={}",
                                                 updated.id(), error);
                                        return Mono.empty();
                                    })
                                    .thenReturn(result));
                })
                .onErrorResume(error -> {
                    if (error instanceof BusinessException) {
                        return Mono.error(error);
                    }
                    return accountRepository.restoreBalance(command.accountId(), plan.delta.negate())
                            .onErrorResume(compensationError -> {
                                 log.error("No se pudo compensar el saldo accountId={}",
                                         command.accountId(), compensationError);
                                return Mono.empty();
                            })
                            .then(Mono.error(error));
                });
    }

    private Mono<Transaction> saveCommissionIfNeeded(Account updated, Transaction primary,
                                                      MovementPlan plan, MovementCommand command) {
        if (plan.commission.signum() == 0) {
            return Mono.empty();
        }
        Transaction commission = new Transaction(
                UUID.randomUUID().toString(), updated.id(), updated.customerId(),
                TransactionType.COMISION, plan.commission, updated.currency(),
                updated.balance(), "Commission for extra movement", "account-service",
                primary.id(), null, Instant.now(),
                command.idempotencyKey() + ":commission",
                TransactionStatus.COMPLETED);
        return saveAndPublish(commission).thenReturn(commission);
    }

    private Mono<Transaction> saveAndPublish(Transaction transaction) {
        return transactionRepository.save(transaction)
                .flatMap(saved -> eventPublisher.transactionRegistered(saved)
                        .onErrorResume(error -> {
                            log.error("No se pudo publicar transaction-registered transactionId={}", saved.id(), error);
                            return Mono.empty();
                        })
                        .thenReturn(saved));
    }

    @Override
    public Mono<com.banco.account.domain.transaction.model.TransferResult> executeTransfer(TransferCommand command) {
        return Mono.error(new UnsupportedOperationException("TransferService debe ejecutar transferencias"));
    }

    @Override
    public Mono<com.banco.account.domain.shared.PageResult<Transaction>> list(String accountId, Instant from,
                                                                                Instant to, int page, int size) {
        return transactionRepository.findPage(accountId, from, to, page, size);
    }

    @Override
    public Flux<Transaction> last(String accountId, int limit) {
        return transactionRepository.findLast(accountId, limit);
    }

    @Override
    public Mono<com.banco.account.domain.shared.PageResult<
            com.banco.account.domain.shared.CommissionReportItem>> commissions(
            String customerId, Instant from, Instant to, int page, int size) {
        return transactionRepository.commissionPage(customerId, from, to, page, size);
    }

    private void validateCommand(MovementCommand command) {
        if (command == null || blank(command.accountId()) || blank(command.currency())
                || blank(command.idempotencyKey()) || command.type() == null) {
            throw new BusinessException("BNK-3000", "Los datos del movimiento son obligatorios");
        }
        if (command.amount() == null || money(command.amount()).signum() <= 0) {
            throw new BusinessException("RN-25", "BNK-3001", "El monto debe ser mayor que cero");
        }
        if (command.type() == TransactionType.COMISION) {
            throw new BusinessException("RN-27", "BNK-3000", "COMISION solo puede ser generada por el servicio");
        }
    }

    private static BigDecimal money(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private record MovementPlan(Account account, BigDecimal delta, BigDecimal minimumBalance,
                                BigDecimal commission, String period, boolean newPeriod) {
    }
}
