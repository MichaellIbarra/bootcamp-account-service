package com.banco.account.infrastructure.adapter.out.persistence;

import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.shared.CommissionReportItem;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.limit;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.lookup;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.project;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.skip;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.unwind;

@Component
@RequiredArgsConstructor
public class MongoTransactionPersistenceAdapter implements TransactionRepositoryPort {

    private final TransactionMongoRepository repository;
    private final ReactiveMongoTemplate template;

    @Override
    public Mono<Transaction> save(Transaction transaction) {
        TransactionDocument document = toDocument(transaction);
        if (document.getId() == null) {
            document.setId(UUID.randomUUID().toString());
        }
        return repository.save(document).map(this::toDomain);
    }

    @Override
    public Mono<Transaction> findByIdempotencyKey(String idempotencyKey) {
        return repository.findByIdempotencyKey(idempotencyKey).map(this::toDomain);
    }

    @Override
    public Mono<PageResult<Transaction>> findPage(String accountId, Instant from, Instant to, int page, int size) {
        Query query = transactionQuery(accountId, from, to);
        Query contentQuery = query.with(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "transactionDate")));
        return Mono.zip(template.count(query, TransactionDocument.class),
                        template.find(contentQuery, TransactionDocument.class).map(this::toDomain).collectList())
                .map(result -> new PageResult<>(result.getT2(), page, size, result.getT1()));
    }

    @Override
    public Flux<Transaction> findLast(String accountId, int limit) {
        return template.find(transactionQuery(accountId, null, null)
                        .with(PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "transactionDate"))),
                TransactionDocument.class).map(this::toDomain);
    }

    @Override
    public Mono<PageResult<CommissionReportItem>> commissionPage(String customerId, Instant from, Instant to,
                                                                  int page, int size) {
        Criteria criteria = Criteria.where("transactionType").is(TransactionType.COMISION.name());
        if (customerId != null && !customerId.isBlank()) {
            criteria.and("customerId").is(customerId);
        }
        if (from != null || to != null) {
            Criteria range = Criteria.where("transactionDate");
            if (from != null) {
                range.gte(from);
            }
            if (to != null) {
                range.lt(to);
            }
            criteria.andOperator(range);
        }
        List<AggregationOperation> base = new ArrayList<>();
        base.add(match(criteria));
        base.add(group("accountId")
                .sum("amount").as("totalCommission")
                .count().as("movementCount")
                .first("customerId").as("customerId")
                .first("currency").as("currency"));
        base.add(lookup("accounts", "_id", "_id", "account"));
        base.add(unwind("account", true));
        base.add(project("totalCommission", "movementCount", "customerId", "currency")
                .and("_id").as("accountId")
                .and("account.accountNumber").as("accountNumber")
                .and("account.accountType").as("accountType"));

        Aggregation contentAggregation = newAggregation(withPaging(base, page, size));
        Aggregation countAggregation = newAggregation(base.stream().toList());
        return Mono.zip(template.aggregate(contentAggregation, "transactions", CommissionProjection.class)
                                .map(this::toCommission).collectList(),
                        template.aggregate(countAggregation, "transactions", CommissionProjection.class).count())
                .map(result -> new PageResult<>(result.getT1(), page, size, result.getT2()));
    }

    private static List<AggregationOperation> withPaging(List<AggregationOperation> base, int page, int size) {
        List<AggregationOperation> operations = new ArrayList<>(base);
        operations.add(skip((long) page * size));
        operations.add(limit(size));
        return operations;
    }

    private static Query transactionQuery(String accountId, Instant from, Instant to) {
        Query query = Query.query(Criteria.where("accountId").is(accountId));
        if (from != null || to != null) {
            Criteria range = Criteria.where("transactionDate");
            if (from != null) {
                range.gte(from);
            }
            if (to != null) {
                range.lt(to);
            }
            query.addCriteria(range);
        }
        return query;
    }

    private TransactionDocument toDocument(Transaction transaction) {
        return new TransactionDocument(transaction.id(), transaction.accountId(), transaction.customerId(),
                transaction.type().name(), transaction.amount(), transaction.currency(), transaction.balanceAfter(),
                transaction.description(), transaction.relatedTransactionId(), transaction.originService(),
                transaction.externalReference(), transaction.transactionDate(), transaction.idempotencyKey(),
                transaction.status().name(), null);
    }

    private Transaction toDomain(TransactionDocument document) {
        return new Transaction(document.getId(), document.getAccountId(), document.getCustomerId(),
                enumValue(TransactionType.class, document.getTransactionType(), TransactionType.DEPOSITO),
                document.getAmount(), document.getCurrency(), document.getBalanceAfter(), document.getDescription(),
                document.getRelatedTransactionId(), document.getOriginService(), document.getExternalReference(),
                document.getTransactionDate(), document.getIdempotencyKey(),
                enumValue(TransactionStatus.class, document.getStatus(), TransactionStatus.COMPLETED));
    }

    private CommissionReportItem toCommission(CommissionProjection projection) {
        AccountType accountType;
        try { accountType = AccountType.valueOf(projection.getAccountType()); }
        catch (RuntimeException ex) { accountType = AccountType.CORRIENTE; }
        return new CommissionReportItem(
                projection.getAccountId(), projection.getAccountNumber(), projection.getCustomerId(), accountType,
                projection.getTotalCommission(),
                projection.getMovementCount() == null ? 0 : projection.getMovementCount(),
                projection.getCurrency(), null, null);
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value, T fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
