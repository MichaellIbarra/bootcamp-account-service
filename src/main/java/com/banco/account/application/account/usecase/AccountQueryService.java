package com.banco.account.application.account.usecase;

import com.banco.account.application.account.port.in.AccountQueryUseCase;
import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.domain.account.exception.AccountNotFoundException;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.shared.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.YearMonth;

@Service
@RequiredArgsConstructor
public class AccountQueryService implements AccountQueryUseCase {

    private final AccountRepositoryPort accountRepository;
    private final DailyBalanceRepositoryPort dailyBalanceRepository;

    @Override
    public Mono<Account> get(String accountId) {
        return accountRepository.findById(accountId)
                .switchIfEmpty(Mono.error(new AccountNotFoundException(accountId)));
    }

    @Override
    public Mono<Account> getByAccountNumber(String accountNumber) {
        return accountRepository.findByAccountNumber(accountNumber)
                .switchIfEmpty(Mono.error(new AccountNotFoundException(accountNumber)));
    }

    @Override
    public Mono<PageResult<Account>> list(String customerId, AccountType type, AccountStatus status,
                                          int page, int size) {
        return accountRepository.findPage(customerId, type, status, page, size);
    }

    @Override
    public Mono<Account> close(String accountId) {
        return get(accountId).flatMap(account -> {
            if (account.balance().compareTo(BigDecimal.ZERO) != 0) {
                return Mono.error(new BusinessException("RN-20", "BNK-1004",
                        "No se puede cerrar una cuenta con saldo distinto de cero"));
            }
            if (account.status() == AccountStatus.CLOSED) {
                return Mono.just(account);
            }
            return accountRepository.save(account.withStatus(AccountStatus.CLOSED));
        });
    }

    @Override
    public Mono<DailyAverage> dailyAverage(String accountId, String month) {
        return get(accountId).flatMap(account -> {
            try {
                YearMonth.parse(month);
            } catch (RuntimeException ex) {
                return Mono.error(new BusinessException("RN-100", "BNK-3000", "El mes debe tener formato YYYY-MM"));
            }
            return dailyBalanceRepository.average(account.id(), month, account.currency());
        });
    }
}
