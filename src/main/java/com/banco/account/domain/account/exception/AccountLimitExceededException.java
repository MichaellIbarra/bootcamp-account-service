package com.banco.account.domain.account.exception;

import com.banco.account.shared.BusinessException;

public class AccountLimitExceededException extends BusinessException {

    public AccountLimitExceededException(String customerId, String accountType) {
        super("RN-10", "BNK-1010",
                "Límite de cuentas tipo " + accountType + " alcanzado para cliente " + customerId);
    }
}
