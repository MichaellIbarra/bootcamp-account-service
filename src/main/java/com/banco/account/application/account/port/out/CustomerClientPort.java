package com.banco.account.application.account.port.out;

import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import reactor.core.publisher.Mono;

public interface CustomerClientPort {
    Mono<CustomerSnapshot> findById(String customerId);

    record CustomerSnapshot(String id, CustomerType type, CustomerProfile profile) {
    }
}
