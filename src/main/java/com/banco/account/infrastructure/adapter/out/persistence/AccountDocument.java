package com.banco.account.infrastructure.adapter.out.persistence;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document("accounts")
@CompoundIndex(name = "idx_accounts_customer_type", def = "{'customerId': 1, 'accountType': 1}")
public class AccountDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String accountNumber;
    private String customerId;
    private String customerType;
    private String customerProfile;
    private String accountType;
    private String currency;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal balance;
    private Instant openedAt;
    private String status;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal maintenanceFee;
    private Integer maxMonthlyMovements;
    private Integer freeMovements;
    private Integer movementDayOfMonth;
    private Integer monthlyMovementCount;
    private String monthlyMovementPeriod;
    private List<PartyDocument> holders;
    private List<PartyDocument> signers;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
    @Version
    private Long version;
}
