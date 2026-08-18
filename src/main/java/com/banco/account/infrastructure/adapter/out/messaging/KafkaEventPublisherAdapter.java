package com.banco.account.infrastructure.adapter.out.messaging;

import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.transaction.model.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Slf4j
@Component
@RequiredArgsConstructor
public class KafkaEventPublisherAdapter implements EventPublisherPort {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${banco.kafka.topics.transaction-registered:banco.account.transaction-registered.v1}")
    private String transactionTopic;

    @Value("${banco.kafka.topics.monthly-average:banco.account.monthly-average.v1}")
    private String monthlyAverageTopic;

    @Override
    public Mono<Void> transactionRegistered(Transaction transaction) {
        return dispatch(() -> kafkaTemplate.send(transactionTopic, transaction.accountId(),
                        AccountEvent.transactionRegistered(transaction)), transactionTopic,
                transaction.accountId());
    }

    @Override
    public Mono<Void> monthlyAverage(Account account, DailyAverage average) {
        return dispatch(() -> kafkaTemplate.send(monthlyAverageTopic, account.customerId(),
                        new MonthlyAverageEvent(account.id(), account.customerId(), average.month(),
                                average.average(), average.currency(), average.daysConsidered())),
                monthlyAverageTopic, account.id());
    }

    /**
     * Kafka send is asynchronous, but the first producer creation may perform
     * network setup. Do not make a money endpoint wait for the broker ACK or
     * execute that setup on the reactive event loop.
     */
    private Mono<Void> dispatch(java.util.function.Supplier<java.util.concurrent.CompletableFuture<?>> send,
                                String topic, String aggregateId) {
        return Mono.fromRunnable(() -> send.get().whenComplete((result, error) -> {
                    if (error != null) {
                        log.error("Kafka publish failed topic={} aggregateId={}", topic, aggregateId, error);
                    }
                }))
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    private record MonthlyAverageEvent(String accountId, String customerId, String month,
                                       java.math.BigDecimal dailyAverage, String currency, int daysConsidered) {
    }
}
