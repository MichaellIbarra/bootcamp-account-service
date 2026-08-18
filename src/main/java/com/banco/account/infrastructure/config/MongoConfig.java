package com.banco.account.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.mongodb.config.EnableReactiveMongoAuditing;

/**
 * Habilita createdAt / updatedAt automáticos en los documentos.
 * Los índices se declaran en el documento con @Indexed / @CompoundIndex; revisa la
 * referencia 05 para la lista completa de índices que este servicio necesita.
 */
@Configuration
@EnableReactiveMongoAuditing
@EnableConfigurationProperties(ProductRulesProperties.class)
public class MongoConfig {
}
