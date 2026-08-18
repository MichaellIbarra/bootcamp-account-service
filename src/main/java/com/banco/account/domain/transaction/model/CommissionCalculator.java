package com.banco.account.domain.transaction.model;

import com.banco.account.domain.account.model.Account;
import java.math.BigDecimal;

public final class CommissionCalculator {

    private CommissionCalculator() {
    }

    public static boolean shouldCharge(Account account, int transactionsThisMonth) {
        return transactionsThisMonth >= account.freeMovements();
    }

    public static BigDecimal calculateCommission(Account account, BigDecimal commissionPerExtraMovement) {
        return commissionPerExtraMovement == null ? BigDecimal.ZERO : commissionPerExtraMovement;
    }
}
