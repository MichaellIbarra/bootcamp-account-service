package com.banco.account;

import com.banco.account.application.account.port.in.AccountQueryUseCase;
import com.banco.account.application.account.port.in.OpenAccountUseCase;
import com.banco.account.application.transaction.port.in.TransactionUseCase;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.transaction.model.MovementResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.domain.transaction.model.TransferResult;
import com.banco.account.infrastructure.adapter.in.web.AccountController;
import com.banco.account.infrastructure.adapter.in.web.dto.AccountResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.ListAccounts200Response;
import com.banco.account.infrastructure.adapter.in.web.dto.ListTransactions200Response;
import com.banco.account.infrastructure.adapter.in.web.dto.MovementRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.OpenAccountRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.TransactionResponse;
import com.banco.account.shared.IdempotencyService;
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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountControllerTest {

    @Mock private OpenAccountUseCase openAccountUseCase;
    @Mock private AccountQueryUseCase accountQueryUseCase;
    @Mock private TransactionUseCase transactionUseCase;
    @Mock private IdempotencyService idempotencyService;

    private AccountController controller;
    private Account account;
    private Transaction transaction;

    @BeforeEach
    void setUp() {
        controller = new AccountController(openAccountUseCase, accountQueryUseCase,
                transactionUseCase, idempotencyService);
        account = account("a", new BigDecimal("100.00"));
        transaction = transaction("tx", TransactionType.DEPOSITO);
        lenient().doAnswer(invocation -> invocation.getArgument(3))
                .when(idempotencyService).execute(anyString(), anyString(), any(), any());
    }

    @Test
    void consultasMapeanCuentaSaldoYPromedio() {
        when(accountQueryUseCase.get("a")).thenReturn(Mono.just(account));
        when(accountQueryUseCase.dailyAverage("a", "2026-08"))
                .thenReturn(Mono.just(new DailyAverage("a", "2026-08", new BigDecimal("50.00"), "PEN", 3)));
        StepVerifier.create(controller.getAccount("a", null))
                .assertNext(response -> assertThat(response.getBody().getBalance()).isEqualTo("100.00"))
                .verifyComplete();
        StepVerifier.create(controller.getBalance("a", null))
                .assertNext(response -> assertThat(response.getBody().getAccountId()).isEqualTo("a"))
                .verifyComplete();
        StepVerifier.create(controller.getDailyAverageReport("a", "2026-08", null))
                .assertNext(response -> assertThat(response.getBody().getDailyAverage()).isEqualTo("50.00"))
                .verifyComplete();
    }

    @Test
    void listadosMapeanPaginasYUltimosMovimientos() {
        PageResult<Account> accounts = new PageResult<>(List.of(account), 0, 20, 1);
        PageResult<Transaction> transactions = new PageResult<>(List.of(transaction), 0, 20, 1);
        when(accountQueryUseCase.list("c", AccountType.CORRIENTE, AccountStatus.ACTIVE, 0, 20))
                .thenReturn(Mono.just(accounts));
        when(transactionUseCase.list("a", null, null, 0, 20)).thenReturn(Mono.just(transactions));
        when(transactionUseCase.last("a", 10)).thenReturn(Flux.just(transaction));
        StepVerifier.create(controller.listAccounts("c",
                        com.banco.account.infrastructure.adapter.in.web.dto.AccountType.CORRIENTE,
                        com.banco.account.infrastructure.adapter.in.web.dto.AccountStatus.ACTIVE, null, null, null))
                .assertNext(response -> assertThat(response.getBody().getContent()).hasSize(1)).verifyComplete();
        StepVerifier.create(controller.listTransactions("a", null, null, null, null, null))
                .assertNext(response -> assertThat(response.getBody().getContent()).hasSize(1)).verifyComplete();
        StepVerifier.create(controller.listLastTransactions("a", null, null))
                .assertNext(response -> StepVerifier.create(response.getBody())
                        .expectNextCount(1).verifyComplete()).verifyComplete();
    }

    @Test
    void aperturaDepositoYretiroDeleganConLocation() {
        UUID key = UUID.randomUUID();
        when(openAccountUseCase.open(any())).thenReturn(Mono.just(account));
        OpenAccountRequest openRequest = new OpenAccountRequest("c",
                com.banco.account.infrastructure.adapter.in.web.dto.AccountType.CORRIENTE,
                OpenAccountRequest.CurrencyEnum.PEN);
        openRequest.setInitialDeposit("0.00");
        StepVerifier.create(controller.openAccount(key, Mono.just(openRequest), key, null))
                .assertNext(response -> {
                    assertThat(response.getStatusCode().value()).isEqualTo(201);
                    assertThat(response.getHeaders().getLocation()).hasToString("/api/v1/accounts/a");
                }).verifyComplete();

        MovementRequest movement = new MovementRequest("10.00");
        MovementResult result = new MovementResult(transaction, null, new BigDecimal("110.00"));
        when(accountQueryUseCase.get("a")).thenReturn(Mono.just(account));
        when(transactionUseCase.deposit(any())).thenReturn(Mono.just(result));
        when(transactionUseCase.withdraw(any())).thenReturn(Mono.just(result));
        StepVerifier.create(controller.deposit("a", key, Mono.just(movement), key, null))
                .assertNext(response -> assertThat(response.getStatusCode().value()).isEqualTo(201))
                .verifyComplete();
        StepVerifier.create(controller.withdraw("a", key, Mono.just(movement), key, null))
                .assertNext(response -> assertThat(response.getStatusCode().value()).isEqualTo(201))
                .verifyComplete();
        verify(transactionUseCase).deposit(any());
        verify(transactionUseCase).withdraw(any());
    }

    @Test
    void cierreYreporteComisionesDelegan() {
        when(accountQueryUseCase.close("a")).thenReturn(Mono.just(account.withStatus(AccountStatus.CLOSED)));
        StepVerifier.create(controller.closeAccount("a", null))
                .assertNext(response -> assertThat(response.getStatusCode().value()).isEqualTo(204))
                .verifyComplete();
        PageResult<CommissionReportItem> page = new PageResult<>(List.of(), 0, 20, 0);
        when(transactionUseCase.commissions("c", null, null, 0, 20)).thenReturn(Mono.just(page));
        StepVerifier.create(controller.getCommissionsReport("c", null, null, null, null, null))
                .assertNext(response -> assertThat(response.getBody().getContent()).isEmpty())
                .verifyComplete();
    }

    private Account account(String id, BigDecimal balance) {
        return new Account(id, "001", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.CORRIENTE, "PEN", balance, Instant.EPOCH, AccountStatus.ACTIVE,
                BigDecimal.ZERO, null, 5, null, 0, "2026-08", List.of(), List.of());
    }

    private Transaction transaction(String id, TransactionType type) {
        return new Transaction(id, "a", "c", type, new BigDecimal("10.00"), "PEN",
                new BigDecimal("110.00"), "test", null, "test", null, Instant.EPOCH, id, null);
    }
}
