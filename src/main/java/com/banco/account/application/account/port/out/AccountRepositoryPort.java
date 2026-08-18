package com.banco.account.application.account.port.out;

import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.shared.PageResult;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;

public interface AccountRepositoryPort {
    Mono<Account> save(Account account);
    Mono<Account> findById(String accountId);
    Mono<Account> findByAccountNumber(String accountNumber);
    Mono<Long> countByCustomerIdAndType(String customerId, AccountType type);
    Mono<PageResult<Account>> findPage(String customerId, AccountType type, AccountStatus status, int page, int size);
    Mono<Account> applyBalanceChange(String accountId, BigDecimal delta, BigDecimal minimumBalance,
                                     String movementPeriod, boolean newPeriod);
    Mono<Account> restoreBalance(String accountId, BigDecimal delta);
}
