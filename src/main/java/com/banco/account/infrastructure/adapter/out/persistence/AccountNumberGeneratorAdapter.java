package com.banco.account.infrastructure.adapter.out.persistence;

import com.banco.account.application.account.port.out.AccountNumberGeneratorPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AccountNumberGeneratorAdapter implements AccountNumberGeneratorPort {
    @Override
    public String next() {
        return "0011-0234-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
