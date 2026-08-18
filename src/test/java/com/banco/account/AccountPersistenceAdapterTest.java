package com.banco.account;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.infrastructure.adapter.out.persistence.AccountDocument;
import com.banco.account.infrastructure.adapter.out.persistence.AccountMongoRepository;
import com.banco.account.infrastructure.adapter.out.persistence.CommissionProjection;
import com.banco.account.infrastructure.adapter.out.persistence.DailyBalanceDocument;
import com.banco.account.infrastructure.adapter.out.persistence.MongoAccountPersistenceAdapter;
import com.banco.account.infrastructure.adapter.out.persistence.MongoDailyBalancePersistenceAdapter;
import com.banco.account.infrastructure.adapter.out.persistence.MongoTransactionPersistenceAdapter;
import com.banco.account.infrastructure.adapter.out.persistence.TransactionDocument;
import com.banco.account.infrastructure.adapter.out.persistence.TransactionMongoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountPersistenceAdapterTest {

    @Mock private AccountMongoRepository accountRepository;
    @Mock private TransactionMongoRepository transactionRepository;
    @Mock private ReactiveMongoTemplate template;

    private MongoAccountPersistenceAdapter accountAdapter;
    private MongoTransactionPersistenceAdapter transactionAdapter;
    private MongoDailyBalancePersistenceAdapter dailyAdapter;

    @BeforeEach
    void setUp() {
        accountAdapter = new MongoAccountPersistenceAdapter(accountRepository, template);
        transactionAdapter = new MongoTransactionPersistenceAdapter(transactionRepository, template);
        dailyAdapter = new MongoDailyBalancePersistenceAdapter(template);
    }

    @Test
    void accountMapper_preservaCamposYPartiesEnSave() {
        Account account = account("a", new BigDecimal("12.35"));
        when(accountRepository.save(any(AccountDocument.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        StepVerifier.create(accountAdapter.save(account))
                .assertNext(saved -> {
                    assertThat(saved.id()).isEqualTo("a");
                    assertThat(saved.customerType()).isEqualTo(CustomerType.PERSONAL);
                    assertThat(saved.accountType()).isEqualTo(AccountType.CORRIENTE);
                    assertThat(saved.holders()).hasSize(1);
                    assertThat(saved.holders().get(0).fullName()).isEqualTo("Ana");
                }).verifyComplete();
    }

    @Test
    void accountMapper_aplicaFallbacksParaEnumsInvalidosYListasNulas() {
        AccountDocument document = accountDocument("a");
        document.setCustomerType("INVALID");
        document.setCustomerProfile(null);
        document.setAccountType("INVALID");
        document.setStatus("INVALID");
        document.setHolders(null);
        document.setSigners(null);
        when(accountRepository.findById("a")).thenReturn(Mono.just(document));
        StepVerifier.create(accountAdapter.findById("a"))
                .assertNext(account -> {
                    assertThat(account.customerType()).isEqualTo(CustomerType.PERSONAL);
                    assertThat(account.customerProfile()).isEqualTo(CustomerProfile.STANDARD);
                    assertThat(account.accountType()).isEqualTo(AccountType.CORRIENTE);
                    assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
                    assertThat(account.holders()).isEmpty();
                }).verifyComplete();
    }

    @Test
    void accountAdapter_delegaConsultasYActualizacionAtomica() {
        when(template.count(any(Query.class), eq(AccountDocument.class))).thenReturn(Mono.just(4L));
        when(template.find(any(Query.class), eq(AccountDocument.class))).thenReturn(Flux.just(accountDocument("a")));
        when(template.findAndModify(any(Query.class), any(Update.class), any(), eq(AccountDocument.class)))
                .thenReturn(Mono.just(accountDocument("a")));

        StepVerifier.create(accountAdapter.countByCustomerIdAndType("c", AccountType.AHORRO))
                .expectNext(4L).verifyComplete();
        StepVerifier.create(accountAdapter.findPage("c", AccountType.AHORRO, AccountStatus.ACTIVE, 0, 10))
                .assertNext(page -> assertThat(page.content()).hasSize(1)).verifyComplete();
        StepVerifier.create(accountAdapter.applyBalanceChange("a", new BigDecimal("1.00"), BigDecimal.ZERO,
                        "2026-08", false)).expectNextCount(1).verifyComplete();
        StepVerifier.create(accountAdapter.restoreBalance("a", new BigDecimal("1.00")))
                .expectNextCount(1).verifyComplete();
        verify(template, org.mockito.Mockito.times(2)).count(any(Query.class), eq(AccountDocument.class));
    }

    @Test
    void transactionMapper_preservaEstadoEIdempotencyKey() {
        Transaction transaction = transaction("tx", TransactionType.DEPOSITO);
        when(transactionRepository.save(any(TransactionDocument.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(transactionRepository.findByIdempotencyKey("idem"))
                .thenReturn(Mono.just(transactionDocument("tx")));
        StepVerifier.create(transactionAdapter.save(transaction))
                .assertNext(saved -> assertThat(saved.idempotencyKey()).isEqualTo("idem"))
                .verifyComplete();
        StepVerifier.create(transactionAdapter.findByIdempotencyKey("idem"))
                .assertNext(found -> assertThat(found.type()).isEqualTo(TransactionType.DEPOSITO))
                .verifyComplete();
    }

    @Test
    void RN_101_transactionAdapterDelegaReporteDeComisiones() {
        when(template.count(any(Query.class), eq(TransactionDocument.class))).thenReturn(Mono.just(1L));
        when(template.find(any(Query.class), eq(TransactionDocument.class)))
                .thenReturn(Flux.just(transactionDocument("tx")));
        lenient().when(template.aggregate(any(Aggregation.class), eq("transactions"), eq(CommissionProjection.class)))
                .thenReturn(Flux.empty());

        StepVerifier.create(transactionAdapter.findPage("a", null, null, 0, 10))
                .assertNext(page -> assertThat(page.content()).hasSize(1)).verifyComplete();
        StepVerifier.create(transactionAdapter.findLast("a", 10)).expectNextCount(1).verifyComplete();
        StepVerifier.create(transactionAdapter.commissionPage("c", Instant.EPOCH, Instant.now(), 0, 10))
                .assertNext(page -> assertThat(page.content()).isEmpty()).verifyComplete();
    }

    @Test
    void RN_105_reporteDeComisionesUsaAgregacionMongo() {
        lenient().when(template.aggregate(any(Aggregation.class), eq("transactions"),
                eq(CommissionProjection.class))).thenReturn(Flux.empty());

        StepVerifier.create(transactionAdapter.commissionPage("c", null, null, 0, 10))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();

        verify(template, org.mockito.Mockito.atLeastOnce()).aggregate(any(Aggregation.class),
                eq("transactions"), eq(CommissionProjection.class));
    }

    @Test
    void transactionMapper_usaDefaultsParaEnumsDesconocidos() {
        TransactionDocument document = transactionDocument("tx");
        document.setTransactionType("UNKNOWN");
        document.setStatus("UNKNOWN");
        when(transactionRepository.findByIdempotencyKey("bad")).thenReturn(Mono.just(document));
        StepVerifier.create(transactionAdapter.findByIdempotencyKey("bad"))
                .assertNext(transaction -> {
                    assertThat(transaction.type()).isEqualTo(TransactionType.DEPOSITO);
                    assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);
                }).verifyComplete();
    }

    @Test
    void dailyBalance_upsertYaverageConDatosYVacio() {
        when(template.upsert(any(Query.class), any(Update.class), eq(DailyBalanceDocument.class)))
                .thenReturn(Mono.empty());
        StepVerifier.create(dailyAdapter.upsert(account("a", BigDecimal.TEN))).verifyComplete();

        MongoDailyBalancePersistenceAdapter.DailyAverageProjection projection =
                new MongoDailyBalancePersistenceAdapter.DailyAverageProjection();
        projection.setAverage(new BigDecimal("15.50"));
        projection.setDays(3L);
        lenient().when(template.aggregate(any(Aggregation.class), eq("daily_balances"),
                eq(MongoDailyBalancePersistenceAdapter.DailyAverageProjection.class)))
                .thenReturn(Flux.just(projection), Flux.empty());
        StepVerifier.create(dailyAdapter.average("a", "2026-08", "PEN"))
                .assertNext(average -> {
                    assertThat(average.average()).isEqualByComparingTo("15.50");
                    assertThat(average.daysConsidered()).isEqualTo(3);
                }).verifyComplete();

        StepVerifier.create(dailyAdapter.average("a", "2026-08", "PEN"))
                .assertNext(average -> assertThat(average.average()).isEqualByComparingTo("0.00"))
                .verifyComplete();
    }

    private Account account(String id, BigDecimal balance) {
        return new Account(id, "001", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.CORRIENTE, "PEN", balance, Instant.EPOCH, AccountStatus.ACTIVE,
                BigDecimal.ZERO, null, 5, null, 0, "2026-08",
                List.of(new com.banco.account.domain.account.model.Party("DNI", "1", "Ana")), List.of());
    }

    private AccountDocument accountDocument(String id) {
        AccountDocument document = new AccountDocument();
        document.setId(id);
        document.setAccountNumber("001");
        document.setCustomerId("c");
        document.setCustomerType("PERSONAL");
        document.setCustomerProfile("STANDARD");
        document.setAccountType("CORRIENTE");
        document.setCurrency("PEN");
        document.setBalance(BigDecimal.TEN);
        document.setOpenedAt(Instant.EPOCH);
        document.setStatus("ACTIVE");
        document.setMaintenanceFee(BigDecimal.ZERO);
        document.setFreeMovements(5);
        document.setMonthlyMovementCount(0);
        document.setMonthlyMovementPeriod("2026-08");
        document.setHolders(List.of(new com.banco.account.infrastructure.adapter.out.persistence.PartyDocument(
                "DNI", "1", "Ana")));
        document.setSigners(List.of());
        return document;
    }

    private Transaction transaction(String id, TransactionType type) {
        return new Transaction(id, "a", "c", type, new BigDecimal("10.00"), "PEN",
                new BigDecimal("20.00"), "test", null, "test", null, Instant.EPOCH, "idem",
                TransactionStatus.COMPLETED);
    }

    private TransactionDocument transactionDocument(String id) {
        TransactionDocument document = new TransactionDocument();
        document.setId(id);
        document.setAccountId("a");
        document.setCustomerId("c");
        document.setTransactionType("DEPOSITO");
        document.setAmount(new BigDecimal("10.00"));
        document.setCurrency("PEN");
        document.setBalanceAfter(new BigDecimal("20.00"));
        document.setTransactionDate(Instant.EPOCH);
        document.setIdempotencyKey("idem");
        document.setStatus("COMPLETED");
        return document;
    }
}
