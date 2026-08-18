package com.banco.account.domain.shared;

import com.banco.account.domain.account.model.AccountType;

import java.math.BigDecimal;
import java.time.Instant;

public record CommissionReportItem(String accountId, String accountNumber, String customerId,
                                   AccountType accountType, BigDecimal totalCommission,
                                   long movementCount, String currency, Instant from, Instant to) {
}
