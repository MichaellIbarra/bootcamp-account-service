package com.banco.account.application.account.usecase;

import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.domain.account.exception.AccountNotFoundException;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.DailyAverage;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.shared.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountQueryServiceTest {

    @Mock private AccountRepositoryPort accountRepository;
    @Mock private DailyBalanceRepositoryPort dailyBalanceRepository;
    private AccountQueryService service;

    @BeforeEach
    void setUp() {
        service = new AccountQueryService(accountRepository, dailyBalanceRepository);
    }

    @Test
    void RN_20_consultaCuentaInexistenteDevuelveErrorDeDominio() {
        when(accountRepository.findById("missing")).thenReturn(Mono.empty());
        StepVerifier.create(service.get("missing"))
                .expectError(AccountNotFoundException.class).verify();
    }

    @Test
    void consultaListaDelegandoFiltrosYPaginacion() {
        PageResult<Account> result = new PageResult<>(List.of(account("a", BigDecimal.ZERO)), 0, 20, 1);
        when(accountRepository.findPage("c", AccountType.AHORRO, AccountStatus.ACTIVE, 0, 20))
                .thenReturn(Mono.just(result));
        StepVerifier.create(service.list("c", AccountType.AHORRO, AccountStatus.ACTIVE, 0, 20))
                .expectNext(result).verifyComplete();
        verify(accountRepository).findPage("c", AccountType.AHORRO, AccountStatus.ACTIVE, 0, 20);
    }

    @Test
    void RN_20_cerrarCuentaConSaldoEsRechazado() {
        when(accountRepository.findById("a")).thenReturn(Mono.just(account("a", new BigDecimal("1.00"))));
        StepVerifier.create(service.close("a"))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(BusinessException.class)
                        .hasMessageContaining("saldo")).verify();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void cerrarCuentaSinSaldoLaMarcaClosed() {
        Account open = account("a", BigDecimal.ZERO);
        Account closed = open.withStatus(AccountStatus.CLOSED);
        when(accountRepository.findById("a")).thenReturn(Mono.just(open));
        when(accountRepository.save(any())).thenReturn(Mono.just(closed));
        StepVerifier.create(service.close("a")).expectNext(closed).verifyComplete();
        verify(accountRepository).save(closed);
    }

    @Test
    void cerrarCuentaYaCerradaEsIdempotente() {
        Account closed = account("a", BigDecimal.ZERO).withStatus(AccountStatus.CLOSED);
        when(accountRepository.findById("a")).thenReturn(Mono.just(closed));
        StepVerifier.create(service.close("a")).expectNext(closed).verifyComplete();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void RN_100_promedioDiarioValidaMesYConsultaRepositorio() {
        Account account = account("a", BigDecimal.ZERO);
        DailyAverage average = new DailyAverage("a", "2026-08", new BigDecimal("10.00"), "PEN", 2);
        when(accountRepository.findById("a")).thenReturn(Mono.just(account));
        when(dailyBalanceRepository.average("a", "2026-08", "PEN")).thenReturn(Mono.just(average));
        StepVerifier.create(service.dailyAverage("a", "2026-08")).expectNext(average).verifyComplete();
        verify(dailyBalanceRepository).average("a", "2026-08", "PEN");
    }

    @Test
    void RN_100_mesInvalidoNoConsultaPersistencia() {
        when(accountRepository.findById("a")).thenReturn(Mono.just(account("a", BigDecimal.ZERO)));
        StepVerifier.create(service.dailyAverage("a", "bad"))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(BusinessException.class)
                        .hasMessageContaining("YYYY-MM")).verify();
        verify(dailyBalanceRepository, never()).average(any(), any(), any());
    }

    private Account account(String id, BigDecimal balance) {
        return new Account(id, "001", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.CORRIENTE, "PEN", balance, Instant.EPOCH, AccountStatus.ACTIVE,
                BigDecimal.ZERO, null, 5, null, 0, "2026-08", List.of(), List.of());
    }
}
