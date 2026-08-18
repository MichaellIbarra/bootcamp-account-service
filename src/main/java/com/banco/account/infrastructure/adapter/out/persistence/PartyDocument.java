package com.banco.account.infrastructure.adapter.out.persistence;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PartyDocument {
    private String documentType;
    private String documentNumber;
    private String fullName;
}
