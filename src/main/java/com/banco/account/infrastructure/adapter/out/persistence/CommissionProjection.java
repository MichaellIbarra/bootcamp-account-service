package com.banco.account.infrastructure.adapter.out.persistence;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class CommissionProjection {
    private String accountId;
    private String accountNumber;
    private String customerId;
    private String accountType;
    private BigDecimal totalCommission;
    private Long movementCount;
    private String currency;
}
