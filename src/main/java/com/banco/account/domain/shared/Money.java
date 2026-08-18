package com.banco.account.domain.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record Money(BigDecimal amount) {

    public static final Money ZERO = new Money(BigDecimal.ZERO);

    public static Money of(BigDecimal amount) {
        if (amount == null) {
            return ZERO;
        }
        return new Money(amount.setScale(2, RoundingMode.HALF_UP));
    }

    public static Money add(Money a, Money b) {
        return of(a.amount().add(b.amount()));
    }

    public static Money subtract(Money a, Money b) {
        return of(a.amount().subtract(b.amount()));
    }

    public static boolean isPositive(Money money) {
        return money.amount().compareTo(BigDecimal.ZERO) > 0;
    }

    @Override
    public String toString() {
        return amount.toPlainString();
    }
}
