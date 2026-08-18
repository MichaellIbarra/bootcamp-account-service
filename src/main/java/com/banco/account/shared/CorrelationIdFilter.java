package com.banco.account.shared;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Garantiza que toda petición tenga X-Correlation-Id, lo devuelve en la respuesta y lo deja
 * disponible en el Reactor Context para los logs y las llamadas salientes.
 *
 * Sin esto, rastrear una transferencia que pasó por gateway + transfer + account + kafka +
 * reporting es imposible.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter implements WebFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String CONTEXT_KEY = "correlationId";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String correlationId = exchange.getRequest().getHeaders().getFirst(HEADER);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        final String id = correlationId;

        exchange.getResponse().getHeaders().set(HEADER, id);
        ServerWebExchange mutated = exchange.mutate()
                .request(exchange.getRequest().mutate().header(HEADER, id).build())
                .build();

        return chain.filter(mutated)
                .contextWrite(ctx -> ctx.put(CONTEXT_KEY, id));
    }
}
