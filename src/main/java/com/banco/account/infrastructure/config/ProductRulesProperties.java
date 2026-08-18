package com.banco.account.infrastructure.config;

import com.banco.account.domain.account.model.AccountType;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

@Data
@ConfigurationProperties(prefix = "banco.rules")
public class ProductRulesProperties {
    private String currency = "PEN";
    private Map<String, AccountRule> accounts = new HashMap<>();
    private Map<String, ProfileRule> profiles = new HashMap<>();

    public AccountRule forAccount(AccountType type) {
        return accounts.getOrDefault(type.name(), defaults(type));
    }

    public boolean waivesMaintenance(String profile) {
        ProfileRule rule = profiles.get(profile);
        return rule != null && rule.isWaivesMaintenanceFee();
    }

    private AccountRule defaults(AccountType type) {
        return switch (type) {
            case AHORRO -> new AccountRule(BigDecimal.ZERO, 20, 20, new BigDecimal("3.50"), BigDecimal.ZERO, false);
            case CORRIENTE -> new AccountRule(new BigDecimal("12.00"), null, 999, BigDecimal.ZERO,
                    new BigDecimal("100.00"), false);
            case PLAZO_FIJO -> new AccountRule(BigDecimal.ZERO, 1, 1, BigDecimal.ZERO,
                    new BigDecimal("500.00"), true);
        };
    }

    @Data
    public static class AccountRule {
        private BigDecimal maintenanceFee = BigDecimal.ZERO;
        private Integer maxMonthlyMovements;
        private Integer freeMovements = 0;
        private BigDecimal commissionPerExtraMovement = BigDecimal.ZERO;
        private BigDecimal minOpeningAmount = BigDecimal.ZERO;
        private boolean movementDayRequired;

        public AccountRule() {
        }

        public AccountRule(BigDecimal maintenanceFee, Integer maxMonthlyMovements, Integer freeMovements,
                           BigDecimal commissionPerExtraMovement, BigDecimal minOpeningAmount,
                           boolean movementDayRequired) {
            this.maintenanceFee = maintenanceFee;
            this.maxMonthlyMovements = maxMonthlyMovements;
            this.freeMovements = freeMovements;
            this.commissionPerExtraMovement = commissionPerExtraMovement;
            this.minOpeningAmount = minOpeningAmount;
            this.movementDayRequired = movementDayRequired;
        }
    }

    @Data
    public static class ProfileRule {
        private String appliesTo;
        private boolean requiresCreditCard;
        private BigDecimal minMonthlyAverage = BigDecimal.ZERO;
        private boolean waivesMaintenanceFee;
    }
}
