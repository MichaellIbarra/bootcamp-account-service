package com.banco.account.domain.transaction.model;

public record TransferResult(Transaction sourceTransaction, Transaction targetTransaction, Transaction commission) {
}
