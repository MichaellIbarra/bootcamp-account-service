package com.banco.account.application.transaction.usecase;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.in.TransactionUseCase.MovementCommand;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.infrastructure.config.ProductRulesProperties;
import com.banco.account.shared.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MovementServiceTest {

    @Mock private AccountRepositoryPort accountRepository;
    @Mock private TransactionRepositoryPort transactionRepository;
    @Mock private DailyBalanceRepositoryPort dailyBalanceRepository;
    @Mock private EventPublisherPort eventPublisher;

    private ProductRulesProperties rules;
    private MovementService service;

    @BeforeEach
    void setUp() {
        rules = new ProductRulesProperties();
        service = new MovementService(accountRepository, transactionRepository, dailyBalanceRepository,
                eventPublisher, rules);
        lenient().when(transactionRepository.findByIdempotencyKey(any())).thenReturn(Mono.empty());
        lenient().when(transactionRepository.save(any()))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        lenient().when(dailyBalanceRepository.upsert(any())).thenReturn(Mono.empty());
        lenient().when(eventPublisher.transactionRegistered(any())).thenReturn(Mono.empty());
    }

    @Test
    void RN_19_retiroNoPuedeDejarSaldoNegativo() {
        Account account = account("acc-1", new BigDecimal("10.00"), AccountType.CORRIENTE, 0, 999);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));

        StepVerifier.create(service.withdraw(command("20.00", TransactionType.RETIRO, "idem-19")))
                .expectErrorSatisfies(error -> assertRule(error, "RN-19"))
                .verify();
        verify(accountRepository, never()).applyBalanceChange(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void RN_25_movimientoConservaElTipoDelCatalogo() {
        Account account = account("acc-1", new BigDecimal("10.00"), AccountType.CORRIENTE, 0, 999);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(account.withBalance(new BigDecimal("110.00"), 1,
                        YearMonth.now().toString())));

        Transaction transaction = service.deposit(command("100.00", TransactionType.DEPOSITO, "idem-25"))
                .block().transaction();

        assertThat(transaction.type()).isEqualTo(TransactionType.DEPOSITO);
        assertThat(transaction.amount()).isEqualByComparingTo("100.00");
    }

    @Test
    void RN_27_superadoElLimiteGeneraComision() {
        Account account = account("acc-1", new BigDecimal("100.00"), AccountType.AHORRO, 20, 20);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(account.withBalance(new BigDecimal("196.50"), 21,
                        YearMonth.now().toString())));

        var result = service.deposit(command("100.00", TransactionType.DEPOSITO, "idem-27")).block();

        assertThat(result.commission()).isNotNull();
        assertThat(result.commission().type()).isEqualTo(TransactionType.COMISION);
        assertThat(result.commission().amount()).isEqualByComparingTo("3.50");
    }

    @Test
    void RN_28_comisionSeReflejaEnSaldoFinal() {
        Account account = account("acc-1", new BigDecimal("100.00"), AccountType.AHORRO, 20, 20);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(account.withBalance(new BigDecimal("196.50"), 21,
                        YearMonth.now().toString())));

        var result = service.deposit(command("100.00", TransactionType.DEPOSITO, "idem-28")).block();

        assertThat(result.balanceAfter()).isEqualByComparingTo("196.50");
    }

    @Test
    void RN_29_repetirIdempotencyKeyNoDuplicaMovimiento() {
        Transaction existing = new Transaction("tx-1", "acc-1", "cust-1", TransactionType.DEPOSITO,
                new BigDecimal("10.00"), "PEN", new BigDecimal("110.00"), "", null,
                "account-service", null, Instant.now(), "idem-29", null);
        when(transactionRepository.findByIdempotencyKey("idem-29")).thenReturn(Mono.just(existing));

        var result = service.deposit(command("10.00", TransactionType.DEPOSITO, "idem-29")).block();

        assertThat(result.transaction().id()).isEqualTo("tx-1");
        verify(accountRepository, never()).findById(any());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void RN_29_dosDepositosConLaMismaLlaveConservanUnSoloMovimiento() {
        Account account = account("acc-1", new BigDecimal("100.00"), AccountType.CORRIENTE, 0, 999);
        Account updated = account.withBalance(new BigDecimal("110.00"), 1, YearMonth.now().toString());
        AtomicInteger lookups = new AtomicInteger();
        AtomicReference<Transaction> persisted = new AtomicReference<>();

        when(transactionRepository.findByIdempotencyKey("idem-29-repeat"))
                .thenAnswer(invocation -> lookups.getAndIncrement() == 0
                        ? Mono.empty() : Mono.just(persisted.get()));
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(updated));
        doAnswer(invocation -> {
            Transaction transaction = invocation.getArgument(0);
            persisted.set(transaction);
            return Mono.just(transaction);
        }).when(transactionRepository).save(any(Transaction.class));

        var first = service.deposit(command("10.00", TransactionType.DEPOSITO, "idem-29-repeat"))
                .block();
        var second = service.deposit(command("10.00", TransactionType.DEPOSITO, "idem-29-repeat"))
                .block();

        assertThat(first.transaction().id()).isEqualTo(second.transaction().id());
        assertThat(second.balanceAfter()).isEqualByComparingTo("110.00");
        verify(accountRepository, times(1)).applyBalanceChange(any(), any(), any(), any(), anyBoolean());
        verify(transactionRepository, times(1)).save(any(Transaction.class));
    }

    @Test
    void RN_30_registrarMovimientoPublicaEvento() {
        Account account = account("acc-1", new BigDecimal("10.00"), AccountType.CORRIENTE, 0, 999);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(account.withBalance(new BigDecimal("20.00"), 1,
                        YearMonth.now().toString())));

        service.deposit(command("10.00", TransactionType.DEPOSITO, "idem-30")).block();

        verify(eventPublisher).transactionRegistered(any(Transaction.class));
    }

    @Test
    void RN_31_depositoNoRequiereQueElPagadorSeaElTitular() {
        Account account = account("acc-1", new BigDecimal("10.00"), AccountType.CORRIENTE, 0, 999);
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(account.withBalance(new BigDecimal("20.00"), 1,
                        YearMonth.now().toString())));

        StepVerifier.create(service.deposit(command("10.00", TransactionType.DEPOSITO, "idem-31")))
                .expectNextCount(1)
                .verifyComplete();
    }

    @Test
    void RN_18_plazoFijoSoloPermiteMovimientoEnDiaConfigurado() {
        int today = ZonedDateTime.now(ZoneOffset.UTC).getDayOfMonth();
        int otherDay = today == 1 ? 2 : today - 1;
        Account account = account("acc-1", new BigDecimal("100.00"), AccountType.PLAZO_FIJO, 0, 1)
                .withBalance(new BigDecimal("100.00"), 0, YearMonth.now().toString());
        account = new Account(account.id(), account.accountNumber(), account.customerId(), account.customerType(),
                account.customerProfile(), account.accountType(), account.currency(), account.balance(),
                account.openedAt(), account.status(), account.maintenanceFee(), account.maxMonthlyMovements(),
                account.freeMovements(), otherDay, account.monthlyMovementCount(), account.monthlyMovementPeriod(),
                account.holders(), account.signers());
        when(accountRepository.findById("acc-1")).thenReturn(Mono.just(account));

        StepVerifier.create(service.withdraw(command("10.00", TransactionType.RETIRO, "idem-18")))
                .expectErrorSatisfies(error -> assertRule(error, "RN-18"))
                .verify();
    }

    private MovementCommand command(String amount, TransactionType type, String idempotencyKey) {
        return new MovementCommand("acc-1", new BigDecimal(amount), "PEN", type,
                "test", null, "test", idempotencyKey);
    }

    private Account account(String id, BigDecimal balance, AccountType type, int count, int free) {
        return new Account(id, "0011-0234-000000000001", "cust-1", CustomerType.PERSONAL,
                CustomerProfile.STANDARD, type, "PEN", balance, Instant.now(), AccountStatus.ACTIVE,
                type == AccountType.CORRIENTE ? new BigDecimal("12.00") : BigDecimal.ZERO,
                type == AccountType.AHORRO ? 20 : null, free, type == AccountType.PLAZO_FIJO ? 1 : null,
                count, YearMonth.now().toString(), List.of(), List.of());
    }

    private void assertRule(Throwable error, String rule) {
        assertThat(error).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) error).getRule()).isEqualTo(rule);
    }
}
