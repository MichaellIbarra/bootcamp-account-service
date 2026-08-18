package com.banco.account.application.account.usecase;

import com.banco.account.application.account.port.in.OpenAccountUseCase.OpenAccountCommand;
import com.banco.account.application.account.port.out.AccountNumberGeneratorPort;
import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.CreditClientPort;
import com.banco.account.application.account.port.out.CustomerClientPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.account.model.Party;
import com.banco.account.infrastructure.config.ProductRulesProperties;
import com.banco.account.shared.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class OpenAccountServiceTest {

    @Mock private AccountRepositoryPort accountRepository;
    @Mock private AccountNumberGeneratorPort numberGenerator;
    @Mock private CustomerClientPort customerClient;
    @Mock private CreditClientPort creditClient;
    @Mock private TransactionRepositoryPort transactionRepository;
    @Mock private DailyBalanceRepositoryPort dailyBalanceRepository;
    @Mock private EventPublisherPort eventPublisher;

    private ProductRulesProperties rules;
    private OpenAccountService service;

    @BeforeEach
    void setUp() {
        rules = new ProductRulesProperties();
        ProductRulesProperties.ProfileRule vip = new ProductRulesProperties.ProfileRule();
        vip.setWaivesMaintenanceFee(true);
        ProductRulesProperties.ProfileRule pyme = new ProductRulesProperties.ProfileRule();
        pyme.setWaivesMaintenanceFee(true);
        rules.getProfiles().put("VIP", vip);
        rules.getProfiles().put("PYME", pyme);
        service = new OpenAccountService(accountRepository, numberGenerator, customerClient, creditClient,
                rules, transactionRepository, dailyBalanceRepository, eventPublisher);
        lenient().when(numberGenerator.next()).thenReturn("0011-0234-000000000001");
        lenient().when(creditClient.hasOverdueDebt(any())).thenReturn(Mono.just(false));
        lenient().when(transactionRepository.save(any()))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        lenient().when(dailyBalanceRepository.upsert(any())).thenReturn(Mono.empty());
        lenient().when(eventPublisher.transactionRegistered(any())).thenReturn(Mono.empty());
        lenient().when(accountRepository.save(any())).thenAnswer(invocation -> {
            Account account = invocation.getArgument(0);
            return Mono.just(new Account("acc-1", account.accountNumber(), account.customerId(),
                    account.customerType(), account.customerProfile(), account.accountType(), account.currency(),
                    account.balance(), account.openedAt(), account.status(), account.maintenanceFee(),
                    account.maxMonthlyMovements(), account.freeMovements(), account.movementDayOfMonth(),
                    account.monthlyMovementCount(), account.monthlyMovementPeriod(), account.holders(),
                    account.signers()));
        });
    }

    @Test
    void RN_10_clientePersonalSoloUnaCuentaPorTipo() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.STANDARD);
        when(accountRepository.countByCustomerIdAndType("cust-1", AccountType.AHORRO)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.open(command("AHORRO", BigDecimal.ZERO, null, List.of())))
                .expectErrorSatisfies(error -> assertRule(error, "RN-10"))
                .verify();

        verify(accountRepository, never()).save(any());
    }

    @Test
    void RN_11_clienteEmpresarialNoPuedeAbrirAhorro() {
        givenCustomer(CustomerType.EMPRESARIAL, CustomerProfile.STANDARD);

        StepVerifier.create(service.open(command("AHORRO", BigDecimal.ZERO, null,
                        List.of(party("RUC", "20123456789", "Empresa")))))
                .expectErrorSatisfies(error -> assertRule(error, "RN-11"))
                .verify();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void RN_12_cuentaEmpresarialRequiereTitular() {
        givenCustomer(CustomerType.EMPRESARIAL, CustomerProfile.STANDARD);

        StepVerifier.create(service.open(command("CORRIENTE", new BigDecimal("100.00"), null, List.of())))
                .expectErrorSatisfies(error -> assertRule(error, "RN-12"))
                .verify();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void RN_13_clienteConDeudaVencidaNoPuedeAbrirProducto() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.STANDARD);
        when(creditClient.hasOverdueDebt("cust-1")).thenReturn(Mono.just(true));

        StepVerifier.create(service.open(command("AHORRO", BigDecimal.ZERO, null, List.of())))
                .expectErrorSatisfies(error -> assertRule(error, "RN-13"))
                .verify();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void RN_14_perfilVipQuedaExentoDeMantenimiento() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.VIP);
        when(accountRepository.countByCustomerIdAndType("cust-1", AccountType.AHORRO)).thenReturn(Mono.just(0L));

        Account account = service.open(command("AHORRO", BigDecimal.ZERO, null, List.of())).block();

        assertThat(account).isNotNull();
        assertThat(account.maintenanceFee()).isEqualByComparingTo("0.00");
    }

    @Test
    void RN_15_perfilPymeTieneCorrienteSinMantenimiento() {
        givenCustomer(CustomerType.EMPRESARIAL, CustomerProfile.PYME);
        Account account = service.open(command("CORRIENTE", new BigDecimal("100.00"), null,
                List.of(party("RUC", "20123456789", "Empresa")))).block();

        assertThat(account).isNotNull();
        assertThat(account.maintenanceFee()).isEqualByComparingTo("0.00");
    }

    @Test
    void RN_16_ahorroExponeLimiteYMovimientosLibres() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.STANDARD);
        when(accountRepository.countByCustomerIdAndType("cust-1", AccountType.AHORRO)).thenReturn(Mono.just(0L));

        Account account = service.open(command("AHORRO", BigDecimal.ZERO, null, List.of())).block();

        assertThat(account.maxMonthlyMovements()).isEqualTo(20);
        assertThat(account.freeMovements()).isEqualTo(20);
    }

    @Test
    void RN_17_corrienteTieneMantenimientoYSinLimite() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.STANDARD);
        when(accountRepository.countByCustomerIdAndType("cust-1", AccountType.CORRIENTE)).thenReturn(Mono.just(0L));

        Account account = service.open(command("CORRIENTE", new BigDecimal("100.00"), null, List.of())).block();

        assertThat(account.maintenanceFee()).isEqualByComparingTo("12.00");
        assertThat(account.maxMonthlyMovements()).isNull();
    }

    @Test
    void RN_18_plazoFijoRequiereDiaConfigurado() {
        givenCustomer(CustomerType.PERSONAL, CustomerProfile.STANDARD);

        StepVerifier.create(service.open(command("PLAZO_FIJO", new BigDecimal("500.00"), null, List.of())))
                .expectErrorSatisfies(error -> assertRule(error, "RN-18"))
                .verify();
    }

    private void givenCustomer(CustomerType type, CustomerProfile profile) {
        lenient().when(customerClient.findById("cust-1"))
                .thenReturn(Mono.just(new CustomerClientPort.CustomerSnapshot("cust-1", type, profile)));
    }

    private OpenAccountCommand command(String type, BigDecimal initialDeposit, Integer day, List<Party> holders) {
        return new OpenAccountCommand("cust-1", type, "PEN", initialDeposit, day, holders,
                List.of(), "idem-1");
    }

    private Party party(String documentType, String number, String name) {
        return new Party(documentType, number, name);
    }

    private void assertRule(Throwable error, String rule) {
        assertThat(error).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) error).getRule()).isEqualTo(rule);
    }
}
