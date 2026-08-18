package com.banco.account.application.account.port.in;

import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import reactor.core.publisher.Mono;

public interface AccountQueryUseCase {
    Mono<Account> get(String accountId);
    Mono<Account> getByAccountNumber(String accountNumber);
    Mono<PageResult<Account>> list(String customerId, AccountType type, AccountStatus status, int page, int size);
    Mono<Account> close(String accountId);
    Mono<DailyAverage> dailyAverage(String accountId, String month);
}
