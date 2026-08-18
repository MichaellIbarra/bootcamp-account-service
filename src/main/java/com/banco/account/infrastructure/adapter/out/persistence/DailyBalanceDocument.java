package com.banco.account.infrastructure.adapter.out.persistence;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document("daily_balances")
@CompoundIndex(name = "idx_daily_balances_account_date", def = "{'accountId': 1, 'date': -1}", unique = true)
public class DailyBalanceDocument {
    @Id
    private String id;
    private String accountId;
    private String customerId;
    private LocalDate date;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal closingBalance;
    private String currency;
}
