package com.banco.account.infrastructure.adapter.out.messaging;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AccountEventKafkaPublisher {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    private static final String TOPIC_ACCOUNT_OPENED = "banco.account.opened.v1";
    private static final String TOPIC_ACCOUNT_CLOSED = "banco.account.closed.v1";
    private static final String TOPIC_MONTHLY_AVERAGE = "banco.account.monthly-average.v1";

    public void publishAccountOpened(Object payload) {
        kafkaTemplate.send(TOPIC_ACCOUNT_OPENED, payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Error publicando en {}: {}", TOPIC_ACCOUNT_OPENED, ex.getMessage());
                    } else {
                        log.info("Evento publicado en {}: partition={}, offset={}",
                                TOPIC_ACCOUNT_OPENED,
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }

    public void publishAccountClosed(Object payload) {
        kafkaTemplate.send(TOPIC_ACCOUNT_CLOSED, payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Error publicando en {}: {}", TOPIC_ACCOUNT_CLOSED, ex.getMessage());
                    } else {
                        log.info("Evento publicado en {}: partition={}, offset={}",
                                TOPIC_ACCOUNT_CLOSED,
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }

    public void publishMonthlyAverage(Object payload) {
        kafkaTemplate.send(TOPIC_MONTHLY_AVERAGE, payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Error publicando en {}: {}", TOPIC_MONTHLY_AVERAGE, ex.getMessage());
                    } else {
                        log.info("Evento publicado en {}: partition={}, offset={}",
                                TOPIC_MONTHLY_AVERAGE,
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }
}
