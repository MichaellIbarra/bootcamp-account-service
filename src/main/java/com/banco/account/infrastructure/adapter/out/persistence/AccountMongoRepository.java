package com.banco.account.infrastructure.adapter.out.persistence;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface AccountMongoRepository extends ReactiveMongoRepository<AccountDocument, String> {
    Mono<AccountDocument> findByAccountNumber(String accountNumber);
}
