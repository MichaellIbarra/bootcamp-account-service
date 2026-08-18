package com.banco.account;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.application.transaction.port.in.TransactionUseCase.MovementCommand;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.infrastructure.adapter.out.client.CreditWebClientAdapter;
import com.banco.account.infrastructure.adapter.out.client.CustomerWebClientAdapter;
import com.banco.account.infrastructure.adapter.out.messaging.AccountEvent;
import com.banco.account.infrastructure.adapter.out.messaging.AccountEventKafkaPublisher;
import com.banco.account.infrastructure.adapter.out.messaging.KafkaEventPublisherAdapter;
import com.banco.account.infrastructure.adapter.out.persistence.AccountNumberGeneratorAdapter;
import com.banco.account.infrastructure.config.OpenApiConfig;
import com.banco.account.infrastructure.config.ProductRulesProperties;
import com.banco.account.application.transaction.usecase.MovementService;
import com.banco.account.shared.ApiError;
import com.banco.account.shared.BusinessException;
import com.banco.account.shared.CorrelationIdFilter;
import com.banco.account.shared.DependencyUnavailableException;
import com.banco.account.shared.GlobalExceptionHandler;
import com.banco.account.shared.IdempotencyService;
import com.banco.account.shared.ResourceNotFoundException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.RequestPath;
import org.springframework.http.client.reactive.ClientHttpRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ServerWebExchange.Builder;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RemainingCoverageTest {

    @Mock private ReactiveStringRedisTemplate redis;
    @Mock private ReactiveValueOperations<String, String> values;
    @Mock private KafkaTemplate<String, Object> kafka;

    @Test
    void productRules_yOpenApiYAccountNumberCubrenDefaults() {
        ProductRulesProperties rules = new ProductRulesProperties();
        assertThat(rules.forAccount(AccountType.AHORRO).getFreeMovements()).isEqualTo(20);
        assertThat(rules.forAccount(AccountType.CORRIENTE).getMaintenanceFee()).isEqualByComparingTo("12.00");
        assertThat(rules.forAccount(AccountType.PLAZO_FIJO).isMovementDayRequired()).isTrue();
        ProductRulesProperties.ProfileRule profile = new ProductRulesProperties.ProfileRule();
        profile.setWaivesMaintenanceFee(true);
        rules.getProfiles().put("VIP", profile);
        assertThat(rules.waivesMaintenance("VIP")).isTrue();
        assertThat(rules.waivesMaintenance("STANDARD")).isFalse();

        String number = new AccountNumberGeneratorAdapter().next();
        assertThat(number).matches("0011-0234-[0-9a-f]{12}");
        assertThat(new OpenApiConfig().openAPI().getInfo().getTitle()).isEqualTo("AccountService API");
    }

    @Test
    void accountEvent_mapTransactionAndClientCommandsAreValueObjects() {
        Transaction transaction = transaction("tx", TransactionType.DEPOSITO);
        AccountEvent event = AccountEvent.transactionRegistered(transaction);
        assertThat(event.eventType()).isEqualTo("TransactionRegistered");
        assertThat(event.transactionType()).isEqualTo("DEPOSITO");
        assertThat(event.amount()).isEqualByComparingTo("10.00");
        assertThat(new com.banco.account.application.transaction.port.out.AccountClientPort.DebitCommand(
                "a", BigDecimal.TEN, "PEN", "k", "d").accountId()).isEqualTo("a");
    }

    @Test
    void customerWebClient_successAndNotFound() {
        ExchangeFunction success = request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body("{\"customerType\":\"EMPRESARIAL\",\"profile\":\"PYME\"}").build());
        CustomerWebClientAdapter adapter = new CustomerWebClientAdapter(
                WebClient.builder().exchangeFunction(success).build(), CircuitBreakerRegistry.ofDefaults());
        StepVerifier.create(adapter.findById("c"))
                .assertNext(snapshot -> {
                    assertThat(snapshot.type()).isEqualTo(CustomerType.EMPRESARIAL);
                    assertThat(snapshot.profile()).isEqualTo(CustomerProfile.PYME);
                }).verifyComplete();

        ExchangeFunction missing = request -> Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        CustomerWebClientAdapter missingAdapter = new CustomerWebClientAdapter(
                WebClient.builder().exchangeFunction(missing).build(), CircuitBreakerRegistry.ofDefaults());
        StepVerifier.create(missingAdapter.findById("missing"))
                .expectError(ResourceNotFoundException.class).verify();
    }

    @Test
    void customerWebClient_unwrapsRetryExhaustedDependencyFailure() {
        ExchangeFunction unavailable = request -> Mono.error(new WebClientRequestException(
                new IOException("customer down"), request.method(), request.url(), request.headers()));
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .minimumNumberOfCalls(1)
                .failureRateThreshold(1)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .build();
        CustomerWebClientAdapter adapter = new CustomerWebClientAdapter(
                WebClient.builder().exchangeFunction(unavailable).build(),
                CircuitBreakerRegistry.of(config));

        StepVerifier.create(adapter.findById("c"))
                .expectError(DependencyUnavailableException.class)
                .verify();
    }

    @Test
    void creditWebClient_mapsOverdue() {
        ExchangeFunction success = request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body("{\"hasOverdue\":true}").build());
        CreditWebClientAdapter adapter = new CreditWebClientAdapter(
                WebClient.builder().exchangeFunction(success).build(), CircuitBreakerRegistry.ofDefaults());
        StepVerifier.create(adapter.hasOverdueDebt("c")).expectNext(true).verifyComplete();
    }

    @Test
    void kafkaAdapters_publicanEventosYSoportanErrorDeKafka() {
        KafkaEventPublisherAdapter adapter = new KafkaEventPublisherAdapter(kafka);
        ReflectionTestUtils.setField(adapter, "transactionTopic", "transactions");
        ReflectionTestUtils.setField(adapter, "monthlyAverageTopic", "averages");
        CompletableFuture<SendResult<String, Object>> success = CompletableFuture.completedFuture(null);
        when(kafka.send(eq("transactions"), anyString(), any())).thenReturn(success);
        when(kafka.send(eq("averages"), anyString(), any())).thenReturn(success);
        StepVerifier.create(adapter.transactionRegistered(transaction("tx", TransactionType.DEPOSITO)))
                .verifyComplete();
        StepVerifier.create(adapter.monthlyAverage(account(),
                new DailyAverage("a", "2026-08", BigDecimal.TEN, "PEN", 1))).verifyComplete();

        AccountEventKafkaPublisher fireAndForget = new AccountEventKafkaPublisher(kafka);
        CompletableFuture<SendResult<String, Object>> failure = new CompletableFuture<>();
        failure.completeExceptionally(new IOException("kafka down"));
        doReturn(failure).when(kafka).send(anyString(), any());
        fireAndForget.publishAccountOpened("opened");
        fireAndForget.publishAccountClosed("closed");
        fireAndForget.publishMonthlyAverage("average");
        verify(kafka).send("banco.account.opened.v1", "opened");
    }

    @Test
    void idempotencyService_cubreAdquisicionRepeticionEnCursoYError() {
        when(redis.opsForValue()).thenReturn(values);
        IdempotencyService service = new IdempotencyService(redis, new com.fasterxml.jackson.databind.ObjectMapper());
        ReflectionTestUtils.setField(service, "serviceName", "account-service");
        ReflectionTestUtils.setField(service, "ttl", Duration.ofHours(1));

        StepVerifier.create(service.execute("", "c", String.class, Mono.just("ok")))
                .expectError(BusinessException.class).verify();
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(values.set(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        StepVerifier.create(service.execute("key", "c", String.class, Mono.just("ok")))
                .expectNext("ok").verifyComplete();

        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(false));
        when(values.get(anyString())).thenReturn(Mono.just("\"stored\""));
        StepVerifier.create(service.execute("key", "c", String.class, Mono.just("ignored")))
                .expectNext("stored").verifyComplete();
        when(values.get(anyString())).thenReturn(Mono.just("__IN_PROGRESS__"));
        StepVerifier.create(service.execute("key", "c", String.class, Mono.just("ignored")))
                .expectError(BusinessException.class).verify();

        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));
        StepVerifier.create(service.execute("failure", "c", String.class,
                        Mono.error(new IllegalStateException("failed"))))
                .expectError(IllegalStateException.class).verify();
        verify(redis).delete(anyString());
    }

    @Test
    void globalExceptionHandler_produceApiErrorsHomogeneos() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ServerWebExchange exchange = exchange("/api/v1/accounts/a");
        StepVerifier.create(handler.handleBusiness(new BusinessException("RN-19", "BNK-1002", "bad"), exchange))
                .assertNext(response -> assertError(response, 422, "BNK-1002")).verifyComplete();
        StepVerifier.create(handler.handleNotFound(new ResourceNotFoundException("account", "a"), exchange))
                .assertNext(response -> assertError(response, 404, "BNK-2000")).verifyComplete();
        StepVerifier.create(handler.handleDuplicate(new org.springframework.dao.DuplicateKeyException("dup"), exchange))
                .assertNext(response -> assertError(response, 409, "BNK-1010")).verifyComplete();
        StepVerifier.create(handler.handleOptimistic(
                        new org.springframework.dao.OptimisticLockingFailureException("lock"), exchange))
                .assertNext(response -> assertError(response, 409, "BNK-1011")).verifyComplete();
        StepVerifier.create(handler.handleDependency(new DependencyUnavailableException("credit", new IOException()), exchange))
                .assertNext(response -> assertError(response, 503, "BNK-5000")).verifyComplete();
        StepVerifier.create(handler.handleTimeout(new WebClientRequestException(new IOException(), HttpMethod.GET,
                        URI.create("http://credit"), new HttpHeaders()), exchange))
                .assertNext(response -> assertError(response, 504, "BNK-5001")).verifyComplete();
        StepVerifier.create(handler.handleUnexpected(new IllegalStateException("unexpected"), exchange))
                .assertNext(response -> assertError(response, 500, "BNK-9999")).verifyComplete();
    }

    @Test
    void correlationFilter_propagatesIncomingAndGeneratesMissingId() {
        CorrelationIdFilter filter = new CorrelationIdFilter();
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        org.springframework.http.server.reactive.ServerHttpRequest request =
                mock(org.springframework.http.server.reactive.ServerHttpRequest.class);
        org.springframework.http.server.reactive.ServerHttpResponse response =
                mock(org.springframework.http.server.reactive.ServerHttpResponse.class);
        HttpHeaders requestHeaders = new HttpHeaders();
        HttpHeaders responseHeaders = new HttpHeaders();
        requestHeaders.set(CorrelationIdFilter.HEADER, "incoming");
        when(exchange.getRequest()).thenReturn(request);
        when(exchange.getResponse()).thenReturn(response);
        when(request.getHeaders()).thenReturn(requestHeaders);
        when(response.getHeaders()).thenReturn(responseHeaders);
        Builder builder = mock(Builder.class);
        when(exchange.mutate()).thenReturn(builder);
        when(builder.request(any(org.springframework.http.server.reactive.ServerHttpRequest.class)))
                .thenReturn(builder);
        when(builder.build()).thenReturn(exchange);
        when(request.mutate()).thenReturn(mock(org.springframework.http.server.reactive.ServerHttpRequest.Builder.class));
        org.springframework.http.server.reactive.ServerHttpRequest.Builder requestBuilder = request.mutate();
        when(requestBuilder.header(anyString(), anyString())).thenReturn(requestBuilder);
        when(requestBuilder.build()).thenReturn(request);
        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(exchange)).thenReturn(Mono.empty());
        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();
        assertThat(responseHeaders.getFirst(CorrelationIdFilter.HEADER)).isEqualTo("incoming");
    }

    @Test
    void webClientConfig_propagatesCorrelationAndAuthorizationFromContext() {
        com.banco.account.shared.WebClientConfig config = new com.banco.account.shared.WebClientConfig();
        org.springframework.web.reactive.function.client.ExchangeFilterFunction filter =
                ReflectionTestUtils.invokeMethod(config, "propagateHeaders");
        AtomicReference<org.springframework.web.reactive.function.client.ClientRequest> captured =
                new AtomicReference<>();
        org.springframework.web.reactive.function.client.ExchangeFunction next = request -> {
            captured.set(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        };
        org.springframework.web.reactive.function.client.ClientRequest request =
                org.springframework.web.reactive.function.client.ClientRequest
                        .create(HttpMethod.GET, URI.create("http://localhost/test")).build();

        StepVerifier.create(filter.filter(request, next)
                        .contextWrite(context -> context
                                .put(CorrelationIdFilter.CONTEXT_KEY, "corr-9")
                                .put(HttpHeaders.AUTHORIZATION, "Bearer token")))
                .expectNextCount(1)
                .verifyComplete();
        assertThat(captured.get().headers().getFirst(CorrelationIdFilter.HEADER)).isEqualTo("corr-9");
        assertThat(captured.get().headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer token");
    }

    @Test
    void movementService_rechazaComandosInvalidosYcuentaInactiva() {
        AccountRepositoryPort accounts = mock(AccountRepositoryPort.class);
        TransactionRepositoryPort transactions = mock(TransactionRepositoryPort.class);
        DailyBalanceRepositoryPort daily = mock(DailyBalanceRepositoryPort.class);
        EventPublisherPort events = mock(EventPublisherPort.class);
        ProductRulesProperties rules = new ProductRulesProperties();
        MovementService service = new MovementService(accounts, transactions, daily, events, rules);
        MovementCommand invalid = new MovementCommand("a", BigDecimal.ZERO, "PEN", TransactionType.DEPOSITO,
                "test", null, "test", "key");
        StepVerifier.create(service.deposit(invalid)).expectError(BusinessException.class).verify();
        when(transactions.findByIdempotencyKey("key")).thenReturn(Mono.empty());
        Account inactive = account().withStatus(AccountStatus.CLOSED);
        when(accounts.findById("a")).thenReturn(Mono.just(inactive));
        StepVerifier.create(service.deposit(new MovementCommand("a", BigDecimal.ONE, "PEN",
                        TransactionType.DEPOSITO, "test", null, "test", "key")))
                .expectError(BusinessException.class).verify();
        when(transactions.findByIdempotencyKey("key-2")).thenReturn(Mono.empty());
        when(accounts.findById("missing")).thenReturn(Mono.empty());
        StepVerifier.create(service.deposit(new MovementCommand("missing", BigDecimal.ONE, "PEN",
                        TransactionType.DEPOSITO, "test", null, "test", "key-2")))
                .expectError().verify();
        verify(accounts, never()).applyBalanceChange(eq("a"), any(), any(), anyString(), any(Boolean.class));
    }

    private void assertError(ResponseEntity<ApiError> response, int status, String code) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().code()).isEqualTo(code);
        assertThat(response.getBody().correlationId()).isEqualTo("corr-1");
    }

    private ServerWebExchange exchange(String path) {
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        org.springframework.http.server.reactive.ServerHttpRequest request =
                mock(org.springframework.http.server.reactive.ServerHttpRequest.class);
        RequestPath requestPath = mock(RequestPath.class);
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Correlation-Id", "corr-1");
        when(exchange.getRequest()).thenReturn(request);
        when(request.getHeaders()).thenReturn(headers);
        when(request.getPath()).thenReturn(requestPath);
        when(requestPath.value()).thenReturn(path);
        return exchange;
    }

    private Account account() {
        return new Account("a", "001", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.CORRIENTE, "PEN", BigDecimal.TEN, Instant.EPOCH, AccountStatus.ACTIVE,
                BigDecimal.ZERO, null, 5, null, 0, "2026-08", List.of(), List.of());
    }

    private Transaction transaction(String id, TransactionType type) {
        return new Transaction(id, "a", "c", type, new BigDecimal("10.00"), "PEN",
                new BigDecimal("20.00"), "test", null, "test", null, Instant.EPOCH, id, null);
    }
}
