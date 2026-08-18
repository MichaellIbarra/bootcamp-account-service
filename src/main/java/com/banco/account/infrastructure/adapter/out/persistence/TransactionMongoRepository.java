package com.banco.account.infrastructure.adapter.out.persistence;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface TransactionMongoRepository extends ReactiveMongoRepository<TransactionDocument, String> {
    Mono<TransactionDocument> findByIdempotencyKey(String idempotencyKey);
}
