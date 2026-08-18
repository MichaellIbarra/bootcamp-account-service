package com.banco.account.infrastructure.adapter.out.persistence;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.account.model.Party;
import com.banco.account.domain.shared.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class MongoAccountPersistenceAdapter implements AccountRepositoryPort {

    private final AccountMongoRepository repository;
    private final ReactiveMongoTemplate template;

    @Override
    public Mono<Account> save(Account account) {
        AccountDocument document = toDocument(account);
        if (document.getId() == null) {
            document.setId(UUID.randomUUID().toString());
        }
        return repository.save(document).map(this::toDomain);
    }

    @Override
    public Mono<Account> findById(String accountId) {
        return repository.findById(accountId).map(this::toDomain);
    }

    @Override
    public Mono<Account> findByAccountNumber(String accountNumber) {
        return repository.findByAccountNumber(accountNumber).map(this::toDomain);
    }

    @Override
    public Mono<Long> countByCustomerIdAndType(String customerId, AccountType type) {
        Query query = Query.query(Criteria.where("customerId").is(customerId)
                .and("accountType").is(type.name())
                .and("status").ne(AccountStatus.CLOSED.name()));
        return template.count(query, AccountDocument.class);
    }

    @Override
    public Mono<PageResult<Account>> findPage(String customerId, AccountType type, AccountStatus status,
                                              int page, int size) {
        Query query = new Query();
        if (customerId != null && !customerId.isBlank()) {
            query.addCriteria(Criteria.where("customerId").is(customerId));
        }
        if (type != null) {
            query.addCriteria(Criteria.where("accountType").is(type.name()));
        }
        if (status != null) {
            query.addCriteria(Criteria.where("status").is(status.name()));
        }
        Query contentQuery = query.with(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "openedAt")));
        return Mono.zip(template.count(query, AccountDocument.class),
                        template.find(contentQuery, AccountDocument.class).map(this::toDomain).collectList())
                .map(result -> new PageResult<>(result.getT2(), page, size, result.getT1()));
    }

    @Override
    public Mono<Account> applyBalanceChange(String accountId, BigDecimal delta, BigDecimal minimumBalance,
                                            String movementPeriod, boolean newPeriod) {
        Criteria criteria = Criteria.where("_id").is(accountId)
                .and("status").is(AccountStatus.ACTIVE.name())
                .and("balance").gte(minimumBalance);
        Update update = new Update().inc("balance", delta).set("monthlyMovementPeriod", movementPeriod);
        if (newPeriod) {
            update.set("monthlyMovementCount", 1);
        } else {
            update.inc("monthlyMovementCount", 1);
        }
        return template.findAndModify(Query.query(criteria), update,
                        FindAndModifyOptions.options().returnNew(true), AccountDocument.class)
                .map(this::toDomain);
    }

    @Override
    public Mono<Account> restoreBalance(String accountId, BigDecimal delta) {
        Update update = new Update().inc("balance", delta);
        return template.findAndModify(Query.query(Criteria.where("_id").is(accountId)), update,
                        FindAndModifyOptions.options().returnNew(true), AccountDocument.class)
                .map(this::toDomain);
    }

    private AccountDocument toDocument(Account account) {
        return new AccountDocument(account.id(), account.accountNumber(), account.customerId(),
                enumName(account.customerType()), enumName(account.customerProfile()), enumName(account.accountType()),
                account.currency(), account.balance(), account.openedAt(), enumName(account.status()),
                account.maintenanceFee(), account.maxMonthlyMovements(), account.freeMovements(),
                account.movementDayOfMonth(), account.monthlyMovementCount(), account.monthlyMovementPeriod(),
                account.holders().stream()
                        .map(p -> new PartyDocument(p.documentType(), p.documentNumber(), p.fullName()))
                        .toList(),
                account.signers().stream()
                        .map(p -> new PartyDocument(p.documentType(), p.documentNumber(), p.fullName()))
                        .toList(),
                null, null, null);
    }

    private Account toDomain(AccountDocument document) {
        return new Account(document.getId(), document.getAccountNumber(), document.getCustomerId(),
                enumValue(CustomerType.class, document.getCustomerType(), CustomerType.PERSONAL),
                enumValue(CustomerProfile.class, document.getCustomerProfile(), CustomerProfile.STANDARD),
                enumValue(AccountType.class, document.getAccountType(), AccountType.CORRIENTE), document.getCurrency(),
                document.getBalance(), document.getOpenedAt(),
                enumValue(AccountStatus.class, document.getStatus(), AccountStatus.ACTIVE),
                document.getMaintenanceFee(),
                document.getMaxMonthlyMovements(), document.getFreeMovements(), document.getMovementDayOfMonth(),
                document.getMonthlyMovementCount(), document.getMonthlyMovementPeriod(),
                toParties(document.getHolders()), toParties(document.getSigners()));
    }

    private static List<Party> toParties(List<PartyDocument> parties) {
        return parties == null ? List.of() : parties.stream()
                .map(p -> new Party(p.getDocumentType(), p.getDocumentNumber(), p.getFullName())).toList();
    }

    private static String enumName(Enum<?> value) { return value == null ? null : value.name(); }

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
