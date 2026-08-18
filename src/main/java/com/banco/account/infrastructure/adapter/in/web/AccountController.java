package com.banco.account.infrastructure.adapter.in.web;

import com.banco.account.application.account.port.in.AccountQueryUseCase;
import com.banco.account.application.account.port.in.OpenAccountUseCase;
import com.banco.account.application.transaction.port.in.TransactionUseCase;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.Party;
import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.MovementResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.domain.transaction.model.TransferResult;
import com.banco.account.infrastructure.adapter.in.web.api.AccountsApi;
import com.banco.account.infrastructure.adapter.in.web.api.TransactionsApi;
import com.banco.account.infrastructure.adapter.in.web.dto.AccountResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.BalanceResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.DailyAverageResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.ExecuteTransferRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.ExecuteTransferResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.GetCommissionsReport200Response;
import com.banco.account.infrastructure.adapter.in.web.dto.InternalMovementRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.ListAccounts200Response;
import com.banco.account.infrastructure.adapter.in.web.dto.ListTransactions200Response;
import com.banco.account.infrastructure.adapter.in.web.dto.MovementRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.OpenAccountRequest;
import com.banco.account.infrastructure.adapter.in.web.dto.TransactionResponse;
import com.banco.account.infrastructure.adapter.in.web.dto.TransactionResultResponse;
import com.banco.account.shared.IdempotencyService;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@RestController
public class AccountController implements AccountsApi, TransactionsApi {

    private final OpenAccountUseCase openAccountUseCase;
    private final AccountQueryUseCase accountQueryUseCase;
    private final TransactionUseCase movementUseCase;
    private final TransactionUseCase transferUseCase;
    private final IdempotencyService idempotencyService;

    @Autowired
    public AccountController(OpenAccountUseCase openAccountUseCase,
                             AccountQueryUseCase accountQueryUseCase,
                             @Qualifier("movementService") TransactionUseCase movementUseCase,
                             @Qualifier("transferService") TransactionUseCase transferUseCase,
                             IdempotencyService idempotencyService) {
        this.openAccountUseCase = openAccountUseCase;
        this.accountQueryUseCase = accountQueryUseCase;
        this.movementUseCase = movementUseCase;
        this.transferUseCase = transferUseCase;
        this.idempotencyService = idempotencyService;
    }

    /**
     * Backward-compatible constructor for unit tests that use one transaction port.
     * Spring uses the qualified constructor above so each responsibility remains explicit.
     */
    public AccountController(OpenAccountUseCase openAccountUseCase,
                             AccountQueryUseCase accountQueryUseCase,
                             TransactionUseCase transactionUseCase,
                             IdempotencyService idempotencyService) {
        this(openAccountUseCase, accountQueryUseCase, transactionUseCase, transactionUseCase,
                idempotencyService);
    }

    @Override
    public Mono<ResponseEntity<Void>> closeAccount(String accountId, ServerWebExchange exchange) {
        return accountQueryUseCase.close(accountId)
                .thenReturn(ResponseEntity.noContent().build());
    }

    @Override
    public Mono<ResponseEntity<AccountResponse>> getAccount(String accountId, ServerWebExchange exchange) {
        return accountQueryUseCase.get(accountId).map(account -> ResponseEntity.ok(toAccountResponse(account)));
    }

    @Override
    public Mono<ResponseEntity<AccountResponse>> getAccountByNumber(String accountNumber,
                                                                      UUID xCorrelationId,
                                                                      ServerWebExchange exchange) {
        return accountQueryUseCase.getByAccountNumber(accountNumber)
                .map(account -> ResponseEntity.ok(toAccountResponse(account)));
    }

    @Override
    public Mono<ResponseEntity<BalanceResponse>> getBalance(String accountId, ServerWebExchange exchange) {
        return accountQueryUseCase.get(accountId)
                .map(account -> ResponseEntity.ok(toBalanceResponse(account)));
    }

    @Override
    public Mono<ResponseEntity<DailyAverageResponse>> getDailyAverageReport(
            String accountId, String month, ServerWebExchange exchange) {
        return accountQueryUseCase.dailyAverage(accountId, month)
                .map(result -> ResponseEntity.ok(toDailyAverageResponse(result)));
    }

    @Override
    public Mono<ResponseEntity<ListAccounts200Response>> listAccounts(
            String customerId,
            com.banco.account.infrastructure.adapter.in.web.dto.AccountType type,
            com.banco.account.infrastructure.adapter.in.web.dto.AccountStatus status,
            Integer page,
            Integer size,
            ServerWebExchange exchange) {
        int currentPage = page == null ? 0 : page;
        int pageSize = size == null ? 20 : size;
        AccountType accountType = type == null ? null : AccountType.valueOf(type.name());
        AccountStatus accountStatus = status == null ? null : AccountStatus.valueOf(status.name());
        return accountQueryUseCase.list(customerId, accountType, accountStatus, currentPage, pageSize)
                .map(result -> ResponseEntity.ok(toAccountsPage(result)));
    }

    @Override
    public Mono<ResponseEntity<AccountResponse>> openAccount(
            UUID idempotencyKey,
            Mono<OpenAccountRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return request.flatMap(body -> {
            String key = idempotencyKey.toString();
            OpenAccountUseCase.OpenAccountCommand command = new OpenAccountUseCase.OpenAccountCommand(
                    body.getCustomerId(), body.getAccountType().name(), body.getCurrency().getValue(),
                    parseMoney(body.getInitialDeposit()), body.getMovementDayOfMonth(),
                    toDomainParties(body.getHolders()), toDomainParties(body.getSigners()), key);
            Mono<AccountResponse> operation = openAccountUseCase.open(command).map(this::toAccountResponse);
            return idempotencyService.execute(key, body.getCustomerId(), AccountResponse.class, operation);
        }).map(response -> ResponseEntity.created(URI.create("/api/v1/accounts/" + response.getId()))
                .body(response));
    }

    @Override
    public Mono<ResponseEntity<TransactionResultResponse>> deposit(
            String accountId,
            UUID idempotencyKey,
            Mono<MovementRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return movementRequest(request, accountId, idempotencyKey, TransactionType.DEPOSITO, false)
                .map(response -> ResponseEntity.created(URI.create(
                        "/api/v1/accounts/" + accountId + "/transactions/" + response.getTransaction().getId()))
                        .body(response));
    }

    @Override
    public Mono<ResponseEntity<TransactionResultResponse>> withdraw(
            String accountId,
            UUID idempotencyKey,
            Mono<MovementRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return movementRequest(request, accountId, idempotencyKey, TransactionType.RETIRO, true)
                .map(response -> ResponseEntity.created(URI.create(
                        "/api/v1/accounts/" + accountId + "/transactions/" + response.getTransaction().getId()))
                        .body(response));
    }

    @Override
    public Mono<ResponseEntity<TransactionResultResponse>> debitAccount(
            String accountId,
            UUID idempotencyKey,
            Mono<InternalMovementRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return internalMovementRequest(request, accountId, idempotencyKey, true)
                .map(response -> ResponseEntity.created(URI.create(
                        "/api/v1/accounts/" + accountId + "/transactions/" + response.getTransaction().getId()))
                        .body(response));
    }

    @Override
    public Mono<ResponseEntity<TransactionResultResponse>> creditAccount(
            String accountId,
            UUID idempotencyKey,
            Mono<InternalMovementRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return internalMovementRequest(request, accountId, idempotencyKey, false)
                .map(response -> ResponseEntity.created(URI.create(
                        "/api/v1/accounts/" + accountId + "/transactions/" + response.getTransaction().getId()))
                        .body(response));
    }

    @Override
    public Mono<ResponseEntity<ExecuteTransferResponse>> executeTransfer(
            UUID idempotencyKey,
            Mono<ExecuteTransferRequest> request,
            UUID xCorrelationId,
            ServerWebExchange exchange) {
        return request.flatMap(body -> accountQueryUseCase.get(body.getSourceAccountId())
                .flatMap(source -> {
                    String key = idempotencyKey.toString();
                    TransactionUseCase.TransferCommand command = new TransactionUseCase.TransferCommand(
                            body.getSourceAccountId(), body.getTargetAccountId(), parseMoney(body.getAmount()),
                            body.getCurrency().getValue(), body.getTransferId(), body.getDescription(), key);
                    Mono<ExecuteTransferResponse> operation = transferUseCase.executeTransfer(command)
                            .map(this::toTransferResponse);
                    return idempotencyService.execute(key, source.customerId(),
                            ExecuteTransferResponse.class, operation);
                }))
                .map(response -> ResponseEntity.created(URI.create("/api/v1/accounts/transfers/" + idempotencyKey))
                        .body(response));
    }

    @Override
    public Mono<ResponseEntity<ListTransactions200Response>> listTransactions(
            String accountId,
            OffsetDateTime from,
            OffsetDateTime to,
            Integer page,
            Integer size,
            ServerWebExchange exchange) {
        int currentPage = page == null ? 0 : page;
        int pageSize = size == null ? 20 : size;
        return movementUseCase.list(accountId, instant(from), instant(to), currentPage, pageSize)
                .map(result -> ResponseEntity.ok(toTransactionsPage(result)));
    }

    @Override
    public Mono<ResponseEntity<Flux<TransactionResponse>>> listLastTransactions(
            String accountId, Integer limit, ServerWebExchange exchange) {
        int currentLimit = limit == null ? 10 : limit;
        return Mono.just(ResponseEntity.ok(movementUseCase.last(accountId, currentLimit)
                .map(this::toTransactionResponse)));
    }

    @Override
    public Mono<ResponseEntity<GetCommissionsReport200Response>> getCommissionsReport(
            String customerId,
            OffsetDateTime from,
            OffsetDateTime to,
            Integer page,
            Integer size,
            ServerWebExchange exchange) {
        int currentPage = page == null ? 0 : page;
        int pageSize = size == null ? 20 : size;
        return movementUseCase.commissions(customerId, instant(from), instant(to), currentPage, pageSize)
                .map(result -> ResponseEntity.ok(toCommissionsPage(result)));
    }

    private Mono<TransactionResultResponse> movementRequest(
            Mono<MovementRequest> request,
            String accountId,
            UUID idempotencyKey,
            TransactionType type,
            boolean debit) {
        return request.flatMap(body -> accountQueryUseCase.get(accountId)
                .flatMap(account -> {
                    String key = idempotencyKey.toString();
                    TransactionUseCase.MovementCommand command = new TransactionUseCase.MovementCommand(
                            accountId, parseMoney(body.getAmount()), body.getCurrency().getValue(), type,
                            "account-service", null, body.getDescription(), key);
                    Mono<TransactionResultResponse> operation = (debit
                            ? movementUseCase.withdraw(command)
                            : movementUseCase.deposit(command)).map(this::toMovementResponse);
                    return idempotencyService.execute(key, account.customerId(),
                            TransactionResultResponse.class, operation);
                }));
    }

    private Mono<TransactionResultResponse> internalMovementRequest(
            Mono<InternalMovementRequest> request,
            String accountId,
            UUID idempotencyKey,
            boolean debit) {
        return request.flatMap(body -> accountQueryUseCase.get(accountId)
                .flatMap(account -> {
                    String key = idempotencyKey.toString();
                    TransactionUseCase.MovementCommand command = new TransactionUseCase.MovementCommand(
                            accountId, parseMoney(body.getAmount()), body.getCurrency().getValue(),
                            TransactionType.valueOf(body.getTransactionType().name()), body.getOriginService(),
                            body.getExternalReference(), body.getDescription(), key);
                    Mono<TransactionResultResponse> operation = (debit
                            ? movementUseCase.debit(command)
                            : movementUseCase.credit(command)).map(this::toMovementResponse);
                    return idempotencyService.execute(key, account.customerId(),
                            TransactionResultResponse.class, operation);
                }));
    }

    private AccountResponse toAccountResponse(Account account) {
        AccountResponse response = new AccountResponse();
        response.setId(account.id());
        response.setAccountNumber(account.accountNumber());
        response.setCustomerId(account.customerId());
        response.setAccountType(com.banco.account.infrastructure.adapter.in.web.dto.AccountType
                .valueOf(account.accountType().name()));
        response.setCurrency(account.currency());
        response.setBalance(formatMoney(account.balance()));
        response.setMaintenanceFee(formatMoney(account.maintenanceFee()));
        response.setMaxMonthlyMovements(account.maxMonthlyMovements());
        response.setFreeMovementsRemaining(account.freeMovementsRemaining());
        response.setMovementDayOfMonth(account.movementDayOfMonth());
        response.setHolders(toDtoParties(account.holders()));
        response.setSigners(toDtoParties(account.signers()));
        response.setStatus(com.banco.account.infrastructure.adapter.in.web.dto.AccountStatus
                .valueOf(account.status().name()));
        response.setOpenedAt(OffsetDateTime.ofInstant(account.openedAt(), ZoneOffset.UTC));
        return response;
    }

    private BalanceResponse toBalanceResponse(Account account) {
        BalanceResponse response = new BalanceResponse();
        response.setAccountId(account.id());
        response.setAccountNumber(account.accountNumber());
        response.setBalance(formatMoney(account.balance()));
        response.setCurrency(account.currency());
        response.setAsOf(OffsetDateTime.now(ZoneOffset.UTC));
        return response;
    }

    private DailyAverageResponse toDailyAverageResponse(DailyAverage result) {
        DailyAverageResponse response = new DailyAverageResponse();
        response.setAccountId(result.accountId());
        response.setMonth(result.month());
        response.setDailyAverage(formatMoney(result.average()));
        response.setCurrency(result.currency());
        response.setDaysConsidered(result.daysConsidered());
        return response;
    }

    private ListAccounts200Response toAccountsPage(PageResult<Account> result) {
        List<AccountResponse> accounts = result.content().stream().map(this::toAccountResponse).toList();
        return new ListAccounts200Response(accounts, result.page(), result.size(), result.totalElements(),
                result.totalPages());
    }

    private ListTransactions200Response toTransactionsPage(PageResult<Transaction> result) {
        List<TransactionResponse> transactions = result.content().stream()
                .map(this::toTransactionResponse).toList();
        return new ListTransactions200Response(transactions, result.page(), result.size(), result.totalElements(),
                result.totalPages());
    }

    private GetCommissionsReport200Response toCommissionsPage(PageResult<CommissionReportItem> result) {
        List<com.banco.account.infrastructure.adapter.in.web.dto.CommissionReportItem> items = result.content().stream()
                .map(this::toCommissionReportItem).toList();
        return new GetCommissionsReport200Response(items, result.page(), result.size(), result.totalElements(),
                result.totalPages());
    }

    private TransactionResultResponse toMovementResponse(MovementResult result) {
        TransactionResultResponse response = new TransactionResultResponse();
        response.setTransaction(toTransactionResponse(result.transaction()));
        if (result.commission() != null) {
            response.setCommission(toTransactionResponse(result.commission()));
        }
        response.setBalanceAfter(formatMoney(result.balanceAfter()));
        return response;
    }

    private ExecuteTransferResponse toTransferResponse(TransferResult result) {
        ExecuteTransferResponse response = new ExecuteTransferResponse();
        response.setSourceTransaction(toTransactionResponse(result.sourceTransaction()));
        response.setTargetTransaction(toTransactionResponse(result.targetTransaction()));
        if (result.commission() != null) {
            response.setCommission(toTransactionResponse(result.commission()));
        }
        return response;
    }

    private TransactionResponse toTransactionResponse(Transaction transaction) {
        TransactionResponse response = new TransactionResponse();
        response.setId(transaction.id());
        response.setAccountId(transaction.accountId());
        response.setTransactionType(com.banco.account.infrastructure.adapter.in.web.dto.TransactionType
                .valueOf(transaction.type().name()));
        response.setAmount(formatMoney(transaction.amount()));
        response.setCurrency(transaction.currency());
        response.setBalanceAfter(formatMoney(transaction.balanceAfter()));
        response.setDescription(transaction.description());
        response.setOriginService(transaction.originService());
        response.setExternalReference(transaction.externalReference());
        response.setCreatedAt(OffsetDateTime.ofInstant(transaction.transactionDate(), ZoneOffset.UTC));
        return response;
    }

    private com.banco.account.infrastructure.adapter.in.web.dto.CommissionReportItem toCommissionReportItem(
            CommissionReportItem item) {
        com.banco.account.infrastructure.adapter.in.web.dto.CommissionReportItem response =
                new com.banco.account.infrastructure.adapter.in.web.dto.CommissionReportItem();
        response.setAccountId(item.accountId());
        response.setAccountNumber(item.accountNumber());
        response.setCustomerId(item.customerId());
        response.setAccountType(com.banco.account.infrastructure.adapter.in.web.dto.AccountType
                .valueOf(item.accountType().name()));
        response.setTotalCommission(formatMoney(item.totalCommission()));
        response.setMovementCount(item.movementCount());
        response.setCurrency(item.currency());
        return response;
    }

    private static List<Party> toDomainParties(
            List<com.banco.account.infrastructure.adapter.in.web.dto.Party> parties) {
        if (parties == null) {
            return List.of();
        }
        return parties.stream().map(p -> new Party(p.getDocumentType().getValue(),
                p.getDocumentNumber(), p.getFullName())).toList();
    }

    private static List<com.banco.account.infrastructure.adapter.in.web.dto.Party> toDtoParties(List<Party> parties) {
        return parties.stream().map(p -> new com.banco.account.infrastructure.adapter.in.web.dto.Party(
                com.banco.account.infrastructure.adapter.in.web.dto.Party.DocumentTypeEnum.fromValue(p.documentType()),
                p.documentNumber(), p.fullName())).toList();
    }

    private static BigDecimal parseMoney(String value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static String formatMoney(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static Instant instant(OffsetDateTime dateTime) {
        return dateTime == null ? null : dateTime.toInstant();
    }
}
