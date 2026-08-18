package com.banco.account.domain.account.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

/** Aggregate root for a bank account. It contains only domain state. */
public record Account(
        String id,
        String accountNumber,
        String customerId,
        CustomerType customerType,
        CustomerProfile customerProfile,
        AccountType accountType,
        String currency,
        BigDecimal balance,
        Instant openedAt,
        AccountStatus status,
        BigDecimal maintenanceFee,
        Integer maxMonthlyMovements,
        Integer freeMovements,
        Integer movementDayOfMonth,
        Integer monthlyMovementCount,
        String monthlyMovementPeriod,
        List<Party> holders,
        List<Party> signers) {

    public Account {
        balance = money(balance);
        maintenanceFee = money(maintenanceFee);
        monthlyMovementCount = monthlyMovementCount == null ? 0 : monthlyMovementCount;
        freeMovements = freeMovements == null ? 0 : freeMovements;
        holders = holders == null ? List.of() : List.copyOf(holders);
        signers = signers == null ? List.of() : List.copyOf(signers);
    }

    public Account withBalance(BigDecimal newBalance, Integer newMovementCount, String period) {
        return new Account(id, accountNumber, customerId, customerType, customerProfile, accountType,
                currency, newBalance, openedAt, status, maintenanceFee, maxMonthlyMovements,
                freeMovements, movementDayOfMonth, newMovementCount, period, holders, signers);
    }

    public Account withStatus(AccountStatus newStatus) {
        return new Account(id, accountNumber, customerId, customerType, customerProfile, accountType,
                currency, balance, openedAt, newStatus, maintenanceFee, maxMonthlyMovements,
                freeMovements, movementDayOfMonth, monthlyMovementCount, monthlyMovementPeriod,
                holders, signers);
    }

    public int freeMovementsRemaining() {
        return Math.max(0, freeMovements - monthlyMovementCount);
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
