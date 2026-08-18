package com.banco.account.domain.account.model;

import java.math.BigDecimal;
import java.util.Map;

public record AccountRules(
        Map<String, Integer> personalMaxByType,
        int savingsMaxMovements,
        BigDecimal savingsCommissionRate,
        BigDecimal checkingCommissionRate,
        Map<String, BigDecimal> minInitialDeposit
) {

    public static AccountRules defaultRules() {
        return new AccountRules(
                Map.of("AHORRO", 2, "CORRIENTE", 1, "PLAZO_FIJO", 3),
                15,
                new BigDecimal("5.00"),
                new BigDecimal("3.00"),
                Map.of("AHORRO", new BigDecimal("0.00"), "CORRIENTE", new BigDecimal("0.00"),
                        "PLAZO_FIJO", new BigDecimal("100.00"))
        );
    }
}
