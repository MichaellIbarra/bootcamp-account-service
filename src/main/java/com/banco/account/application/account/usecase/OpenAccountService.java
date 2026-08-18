package com.banco.account.application.account.usecase;

import com.banco.account.application.account.port.in.OpenAccountUseCase;
import com.banco.account.application.account.port.out.AccountNumberGeneratorPort;
import com.banco.account.application.account.port.out.AccountRepositoryPort;
import com.banco.account.application.account.port.out.CreditClientPort;
import com.banco.account.application.account.port.out.CustomerClientPort;
import com.banco.account.application.account.port.out.DailyBalanceRepositoryPort;
import com.banco.account.application.transaction.port.out.EventPublisherPort;
import com.banco.account.application.transaction.port.out.TransactionRepositoryPort;
import com.banco.account.domain.account.exception.AccountLimitExceededException;
import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import com.banco.account.infrastructure.config.ProductRulesProperties;
import com.banco.account.shared.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;

/** Opens accounts after validating customer, credit and product rules. */
@Service
@RequiredArgsConstructor
public class OpenAccountService implements OpenAccountUseCase {

    private final AccountRepositoryPort accountRepository;
    private final AccountNumberGeneratorPort numberGenerator;
    private final CustomerClientPort customerClient;
    private final CreditClientPort creditClient;
    private final ProductRulesProperties rules;
    private final TransactionRepositoryPort transactionRepository;
    private final DailyBalanceRepositoryPort dailyBalanceRepository;
    private final EventPublisherPort eventPublisher;

    @Override
    public Mono<Account> open(OpenAccountCommand command) {
        return Mono.defer(() -> {
            validateCommand(command);
            AccountType accountType = parseType(command.accountType());
            BigDecimal initialDeposit = money(command.initialDeposit());
            ProductRulesProperties.AccountRule accountRule = rules.forAccount(accountType);
            validateOpeningAmount(initialDeposit, accountRule);
            validateFixedTermDay(accountType, command.movementDayOfMonth(), accountRule);
            return Mono.just(new ParsedCommand(command, accountType, initialDeposit, accountRule));
        }).flatMap(this::validateCustomerAndCreate);
    }

    private Mono<Account> validateCustomerAndCreate(ParsedCommand parsed) {
        return customerClient.findById(parsed.command.customerId())
                .switchIfEmpty(Mono.error(new BusinessException("RN-13", "BNK-2000",
                        "El cliente no existe: " + parsed.command.customerId())))
                .flatMap(customer -> creditClient.hasOverdueDebt(customer.id())
                        .flatMap(overdue -> {
                            if (Boolean.TRUE.equals(overdue)) {
                                return Mono.error(new BusinessException("RN-13", "BNK-1001",
                                        "El cliente tiene deuda vencida"));
                            }
                            return validateProductRules(parsed, customer);
                        }));
    }

    private Mono<Account> validateProductRules(ParsedCommand parsed, CustomerClientPort.CustomerSnapshot customer) {
        if (customer.type() == CustomerType.EMPRESARIAL
                && (parsed.accountType == AccountType.AHORRO || parsed.accountType == AccountType.PLAZO_FIJO)) {
            return Mono.error(new BusinessException("RN-11", "BNK-1005",
                    "Un cliente empresarial no puede abrir una cuenta de ahorro o plazo fijo"));
        }
        if (customer.type() == CustomerType.EMPRESARIAL && parsed.command.holders().isEmpty()) {
            return Mono.error(new BusinessException("RN-12", "BNK-1006",
                    "Una cuenta empresarial requiere al menos un titular"));
        }
        Mono<Long> count = customer.type() == CustomerType.PERSONAL
                ? accountRepository.countByCustomerIdAndType(customer.id(), parsed.accountType)
                : Mono.just(0L);
        return count.flatMap(existing -> {
            if (customer.type() == CustomerType.PERSONAL && existing > 0) {
                return Mono.error(new AccountLimitExceededException(customer.id(), parsed.accountType.name()));
            }
            return createAccount(parsed, customer);
        });
    }

    private Mono<Account> createAccount(ParsedCommand parsed, CustomerClientPort.CustomerSnapshot customer) {
        CustomerProfile profile = customer.profile() == null ? CustomerProfile.STANDARD : customer.profile();
        BigDecimal maintenanceFee = rules.waivesMaintenance(profile.name())
                ? BigDecimal.ZERO : parsed.accountRule.getMaintenanceFee();
        Account account = new Account(
                null,
                numberGenerator.next(),
                customer.id(),
                customer.type(),
                profile,
                parsed.accountType,
                parsed.command.currency(),
                parsed.initialDeposit,
                Instant.now(),
                AccountStatus.ACTIVE,
                maintenanceFee,
                parsed.accountRule.getMaxMonthlyMovements(),
                parsed.accountRule.getFreeMovements(),
                parsed.command.movementDayOfMonth(),
                parsed.initialDeposit.signum() > 0 ? 1 : 0,
                YearMonth.now().toString(),
                parsed.command.holders(),
                parsed.command.signers());

        return accountRepository.save(account)
                .flatMap(saved -> registerOpeningDeposit(saved, parsed))
                .flatMap(saved -> dailyBalanceRepository.upsert(saved).thenReturn(saved));
    }

    private Mono<Account> registerOpeningDeposit(Account account, ParsedCommand parsed) {
        if (parsed.initialDeposit.signum() == 0) {
            return Mono.just(account);
        }
        Transaction transaction = new Transaction(
                null, account.id(), account.customerId(), TransactionType.DEPOSITO,
                parsed.initialDeposit, account.currency(), account.balance(),
                "Initial deposit", "account-service", null, null, Instant.now(),
                parsed.command.idempotencyKey(), TransactionStatus.COMPLETED);
        return transactionRepository.save(transaction)
                .flatMap(eventPublisher::transactionRegistered)
                .thenReturn(account);
    }

    private void validateCommand(OpenAccountCommand command) {
        if (command == null || blank(command.customerId()) || blank(command.accountType())
                || blank(command.currency()) || blank(command.idempotencyKey())) {
            throw new BusinessException("BNK-3000", "Los campos obligatorios de apertura son requeridos");
        }
        if (!"PEN".equals(command.currency()) && !"USD".equals(command.currency())) {
            throw new BusinessException("BNK-3000", "La moneda debe ser PEN o USD");
        }
    }

    private AccountType parseType(String value) {
        try {
            return AccountType.valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("BNK-3000", "Tipo de cuenta no soportado: " + value);
        }
    }

    private void validateOpeningAmount(BigDecimal amount, ProductRulesProperties.AccountRule rule) {
        if (amount.signum() < 0 || amount.compareTo(money(rule.getMinOpeningAmount())) < 0) {
            throw new BusinessException("BNK-1007", "El monto inicial no alcanza el mínimo de apertura");
        }
    }

    private void validateFixedTermDay(AccountType type, Integer day, ProductRulesProperties.AccountRule rule) {
        if (rule.isMovementDayRequired() && (day == null || day < 1 || day > 28)) {
            throw new BusinessException("RN-18", "BNK-3000",
                    "PLAZO_FIJO requiere un día de movimiento entre 1 y 28");
        }
        if (type != AccountType.PLAZO_FIJO && day != null) {
            throw new BusinessException("RN-18", "BNK-3000",
                    "movementDayOfMonth solo aplica a PLAZO_FIJO");
        }
    }

    private static BigDecimal money(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private record ParsedCommand(OpenAccountCommand command, AccountType accountType,
                                 BigDecimal initialDeposit, ProductRulesProperties.AccountRule accountRule) {
    }
}
