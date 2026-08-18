package com.banco.account.application.account.port.in;

import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.Party;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.List;

public interface OpenAccountUseCase {
    Mono<Account> open(OpenAccountCommand command);

    record OpenAccountCommand(String customerId, String accountType, String currency,
                              BigDecimal initialDeposit, Integer movementDayOfMonth,
                              List<Party> holders, List<Party> signers, String idempotencyKey) {
        public OpenAccountCommand {
            holders = holders == null ? List.of() : List.copyOf(holders);
            signers = signers == null ? List.of() : List.copyOf(signers);
        }
    }
}
