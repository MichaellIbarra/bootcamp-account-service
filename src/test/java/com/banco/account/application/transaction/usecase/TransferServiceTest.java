package com.banco.account.application.transaction.usecase;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.in.TransactionUseCase.TransferCommand;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.domain.transaction.model.TransferResult;
import com.banco.account.shared.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock private AccountRepositoryPort accountRepository;
    @Mock private TransactionRepositoryPort transactionRepository;
    @Mock private DailyBalanceRepositoryPort dailyBalanceRepository;
    @Mock private EventPublisherPort eventPublisher;
    private TransferService service;

    @BeforeEach
    void setUp() {
        service = new TransferService(accountRepository, transactionRepository,
                dailyBalanceRepository, eventPublisher);
        lenient().when(transactionRepository.findByIdempotencyKey(any())).thenReturn(Mono.empty());
        lenient().when(transactionRepository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        lenient().when(eventPublisher.transactionRegistered(any())).thenReturn(Mono.empty());
        lenient().when(dailyBalanceRepository.upsert(any())).thenReturn(Mono.empty());
        lenient().when(accountRepository.restoreBalance(any(), any())).thenReturn(Mono.empty());
    }

    @Test
    void RN80_transferenciaValidaRegistraDobleAsientoYEventos() {
        Account source = account("source", new BigDecimal("100.00"), AccountStatus.ACTIVE);
        Account target = account("target", BigDecimal.ZERO, AccountStatus.ACTIVE);
        Account updatedSource = source.withBalance(new BigDecimal("60.00"), 1, "2026-08");
        Account updatedTarget = target.withBalance(new BigDecimal("40.00"), 1, "2026-08");
        when(accountRepository.findById("source")).thenReturn(Mono.just(source));
        when(accountRepository.findById("target")).thenReturn(Mono.just(target));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(updatedSource), Mono.just(updatedTarget));

        StepVerifier.create(service.executeTransfer(command("source", "target", "40.00", "idem-80")))
                .assertNext(result -> {
                    assertThat(result.sourceTransaction().type()).isEqualTo(TransactionType.TRANSFERENCIA_ENVIADA);
                    assertThat(result.targetTransaction().type()).isEqualTo(TransactionType.TRANSFERENCIA_RECIBIDA);
                    assertThat(result.sourceTransaction().balanceAfter()).isEqualByComparingTo("60.00");
                    assertThat(result.targetTransaction().balanceAfter()).isEqualByComparingTo("40.00");
                }).verifyComplete();
        verify(transactionRepository, org.mockito.Mockito.times(2)).save(any(Transaction.class));
        verify(eventPublisher, org.mockito.Mockito.times(2)).transactionRegistered(any(Transaction.class));
    }

    @Test
    void RN84_falloAlAcreditarDestinoRevierteElDebito() {
        Account source = account("source", new BigDecimal("100.00"), AccountStatus.ACTIVE);
        Account target = account("target", BigDecimal.ZERO, AccountStatus.ACTIVE);
        Account updatedSource = source.withBalance(new BigDecimal("60.00"), 1, "2026-08");
        when(accountRepository.findById("source")).thenReturn(Mono.just(source));
        when(accountRepository.findById("target")).thenReturn(Mono.just(target));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(updatedSource), Mono.empty());

        StepVerifier.create(service.executeTransfer(command("source", "target", "40.00", "idem-84-rollback")))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(BusinessException.class);
                    assertThat(((BusinessException) error).getRule()).isEqualTo("RN-84");
                }).verify();

        verify(accountRepository).restoreBalance("source", new BigDecimal("40.00"));
        verify(accountRepository, never()).restoreBalance("target", new BigDecimal("-40.00"));
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void RN84_falloAlPersistirAsientosRevierteAmbosSaldos() {
        Account source = account("source", new BigDecimal("100.00"), AccountStatus.ACTIVE);
        Account target = account("target", BigDecimal.ZERO, AccountStatus.ACTIVE);
        Account updatedSource = source.withBalance(new BigDecimal("60.00"), 1, "2026-08");
        Account updatedTarget = target.withBalance(new BigDecimal("40.00"), 1, "2026-08");
        when(accountRepository.findById("source")).thenReturn(Mono.just(source));
        when(accountRepository.findById("target")).thenReturn(Mono.just(target));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.just(updatedSource), Mono.just(updatedTarget));
        doReturn(Mono.error(new IllegalStateException("fallo de persistencia")))
                .when(transactionRepository).save(any(Transaction.class));

        StepVerifier.create(service.executeTransfer(command("source", "target", "40.00", "idem-84-save")))
                .expectError(IllegalStateException.class)
                .verify();

        verify(accountRepository).restoreBalance("source", new BigDecimal("40.00"));
        verify(accountRepository).restoreBalance("target", new BigDecimal("-40.00"));
    }

    @Test
    void RN82_origenYDestinoIgualesSeRechazanAntesDeDebitar() {
        Account same = account("same", new BigDecimal("100.00"), AccountStatus.ACTIVE);
        when(accountRepository.findById("same")).thenReturn(Mono.just(same));
        StepVerifier.create(service.executeTransfer(command("same", "same", "10.00", "idem-82")))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(BusinessException.class)
                        .hasMessageContaining("misma")).verify();
        verify(accountRepository, never()).applyBalanceChange(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void RN84_cuentaInactivaOmonedaIncorrectaSeRechaza() {
        Account source = account("source", BigDecimal.TEN, AccountStatus.CLOSED);
        Account target = account("target", BigDecimal.ZERO, AccountStatus.ACTIVE);
        when(accountRepository.findById("source")).thenReturn(Mono.just(source));
        when(accountRepository.findById("target")).thenReturn(Mono.just(target));
        StepVerifier.create(service.executeTransfer(command("source", "target", "1.00", "idem-84")))
                .expectError(BusinessException.class).verify();

        Account activeSource = account("source-2", BigDecimal.TEN, AccountStatus.ACTIVE);
        Account usdTarget = new Account("target-2", "002", "c2", CustomerType.PERSONAL,
                CustomerProfile.STANDARD, AccountType.CORRIENTE, "USD", BigDecimal.ZERO, Instant.EPOCH,
                AccountStatus.ACTIVE, BigDecimal.ZERO, null, 5, null, 0, "2026-08", List.of(), List.of());
        when(accountRepository.findById("source-2")).thenReturn(Mono.just(activeSource));
        when(accountRepository.findById("target-2")).thenReturn(Mono.just(usdTarget));
        StepVerifier.create(service.executeTransfer(command("source-2", "target-2", "1.00", "idem-84b")))
                .expectError(BusinessException.class).verify();
    }

    @Test
    void RN19_saldoInsuficienteNoAcreditaDestino() {
        when(accountRepository.findById("source")).thenReturn(Mono.just(account("source", BigDecimal.TEN,
                AccountStatus.ACTIVE)));
        when(accountRepository.findById("target")).thenReturn(Mono.just(account("target", BigDecimal.ZERO,
                AccountStatus.ACTIVE)));
        when(accountRepository.applyBalanceChange(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.empty());
        StepVerifier.create(service.executeTransfer(command("source", "target", "20.00", "idem-19")))
                .expectError(BusinessException.class).verify();
        verify(accountRepository, never()).restoreBalance(any(), any());
    }

    @Test
    void idempotenciaDevuelveLosDosAsientosExistentes() {
        Transaction source = transaction("tx-source", "source", TransactionType.TRANSFERENCIA_ENVIADA);
        Transaction target = transaction("tx-target", "target", TransactionType.TRANSFERENCIA_RECIBIDA);
        when(transactionRepository.findByIdempotencyKey("idem-existing")).thenReturn(Mono.just(source));
        when(transactionRepository.findByIdempotencyKey("idem-existing:target")).thenReturn(Mono.just(target));
        StepVerifier.create(service.executeTransfer(command("source", "target", "1.00", "idem-existing")))
                .expectNext(new TransferResult(source, target, null)).verifyComplete();
        verify(accountRepository, never()).findById(any());
    }

    @Test
    void persistenciaYoperacionesDeConsultaSeDelegan() {
        PageResult<Transaction> page = new PageResult<>(List.of(), 0, 10, 0);
        Transaction tx = transaction("tx", "a", TransactionType.DEPOSITO);
        when(transactionRepository.findPage("a", null, null, 0, 10)).thenReturn(Mono.just(page));
        when(transactionRepository.findLast("a", 10)).thenReturn(Flux.just(tx));
        when(transactionRepository.commissionPage("c", null, null, 0, 10)).thenReturn(Mono.just(new PageResult<>(List.of(), 0, 10, 0)));
        StepVerifier.create(service.list("a", null, null, 0, 10)).expectNext(page).verifyComplete();
        StepVerifier.create(service.last("a", 10)).expectNext(tx).verifyComplete();
        StepVerifier.create(service.commissions("c", null, null, 0, 10)).expectNextCount(1).verifyComplete();
    }

    private TransferCommand command(String source, String target, String amount, String key) {
        return new TransferCommand(source, target, new BigDecimal(amount), "PEN", "transfer-1", "test", key);
    }

    private Account account(String id, BigDecimal balance, AccountStatus status) {
        return new Account(id, id, id + "-customer", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.CORRIENTE, "PEN", balance, Instant.EPOCH, status, BigDecimal.ZERO,
                null, 5, null, 0, "2026-08", List.of(), List.of());
    }

    private Transaction transaction(String id, String accountId, TransactionType type) {
        return new Transaction(id, accountId, "customer", type, BigDecimal.ONE, "PEN", BigDecimal.ONE,
                "test", null, "test", null, Instant.EPOCH, id, null);
    }
}
