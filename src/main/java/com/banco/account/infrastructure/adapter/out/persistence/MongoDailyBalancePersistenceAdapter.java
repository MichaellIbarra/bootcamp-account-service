package com.banco.account.infrastructure.adapter.out.persistence;

import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.shared.DailyAverage;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;

@Component
@RequiredArgsConstructor
public class MongoDailyBalancePersistenceAdapter implements DailyBalanceRepositoryPort {

    private final ReactiveMongoTemplate template;

    @Override
    public Mono<Void> upsert(Account account) {
        LocalDate today = LocalDate.now();
        Query query = Query.query(Criteria.where("accountId").is(account.id()).and("date").is(today));
        Update update = new Update()
                .setOnInsert("_id", UUID.randomUUID().toString())
                .set("accountId", account.id())
                .set("customerId", account.customerId())
                .set("date", today)
                .set("closingBalance", account.balance())
                .set("currency", account.currency());
        return template.upsert(query, update, DailyBalanceDocument.class).then();
    }

    @Override
    public Mono<DailyAverage> average(String accountId, String month, String currency) {
        YearMonth period = YearMonth.parse(month);
        Aggregation aggregation = newAggregation(
                match(Criteria.where("accountId").is(accountId)
                        .and("date").gte(period.atDay(1)).lte(period.atEndOfMonth())),
                group().avg("closingBalance").as("average").count().as("days"));
        return template.aggregate(aggregation, "daily_balances", DailyAverageProjection.class)
                .next()
                .map(result -> new DailyAverage(accountId, month,
                        result.getAverage() == null ? BigDecimal.ZERO.setScale(2) : result.getAverage(),
                        currency, result.getDays() == null ? 0 : result.getDays().intValue()))
                .defaultIfEmpty(new DailyAverage(accountId, month, BigDecimal.ZERO.setScale(2), currency, 0));
    }

    @lombok.Data
    public static class DailyAverageProjection {
        private BigDecimal average;
        private Long days;
    }
}
