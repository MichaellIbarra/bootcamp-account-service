package com.banco.account.domain.account.exception;

import com.banco.account.shared.ResourceNotFoundException;

public class AccountNotFoundException extends ResourceNotFoundException {

    public AccountNotFoundException(String accountId) {
        super("La cuenta", accountId);
    }
}
