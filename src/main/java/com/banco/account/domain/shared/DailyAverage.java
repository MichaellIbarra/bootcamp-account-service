package com.banco.account.domain.shared;

import java.math.BigDecimal;

public record DailyAverage(String accountId, String month, BigDecimal average, String currency, int daysConsidered) {
}
