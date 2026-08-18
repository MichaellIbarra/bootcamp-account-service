package com.banco.account.infrastructure.adapter.out.persistence;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document("transactions")
@CompoundIndex(name = "idx_transactions_account_date", def = "{'accountId': 1, 'transactionDate': -1}")
public class TransactionDocument {
    @Id
    private String id;
    private String accountId;
    private String customerId;
    private String transactionType;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal amount;
    private String currency;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal balanceAfter;
    private String description;
    private String relatedTransactionId;
    private String originService;
    private String externalReference;
    private Instant transactionDate;
    @Indexed(unique = true, sparse = true)
    private String idempotencyKey;
    private String status;
    @CreatedDate
    private Instant createdAt;
}
