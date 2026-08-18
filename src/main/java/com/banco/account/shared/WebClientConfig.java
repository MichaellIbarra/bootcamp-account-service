package com.banco.account.shared;

import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Un WebClient por dependencia. Cada uno con timeout propio y propagación de
 * X-Correlation-Id y Authorization.
 *
 * @LoadBalanced permite usar "lb://customer-service" y que Eureka resuelva la instancia.
 *
 * Borra los beans de los servicios que este microservicio no consuma: un WebClient sin uso
 * obliga a definir una propiedad que a nadie le importa y el arranque falla si falta.
 * Las reglas de producto NO se consumen por WebClient: llegan del Config Server con
 * @ConfigurationProperties(prefix = "banco.rules").
 */
@Configuration
public class WebClientConfig {

    @Value("${banco.clients.customer.url}")
    private String customerUrl;

    @Value("${banco.clients.credit.url}")
    private String creditUrl;

    @Bean
    @LoadBalanced
    public WebClient.Builder loadBalancedWebClientBuilder() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000)
                .responseTimeout(Duration.ofSeconds(2))
                .doOnConnected(conn -> conn.addHandlerLast(new ReadTimeoutHandler(2, TimeUnit.SECONDS)));

        return WebClient.builder()
                .clientConnector(new org.springframework.http.client.reactive.ReactorClientHttpConnector(httpClient))
                .filter(propagateHeaders());
    }

    @Bean
    public WebClient customerWebClient(WebClient.Builder builder) {
        return builder.clone().baseUrl(customerUrl).build();
    }

    @Bean
    public WebClient creditWebClient(WebClient.Builder builder) {
        return builder.clone().baseUrl(creditUrl).build();
    }

    /** Copia el correlationId del Reactor Context a la petición saliente. */
    private ExchangeFilterFunction propagateHeaders() {
        return (request, next) -> reactor.core.publisher.Mono.deferContextual(ctx -> {
            var mutated = org.springframework.web.reactive.function.client.ClientRequest.from(request);
            ctx.getOrEmpty(CorrelationIdFilter.CONTEXT_KEY)
               .ifPresent(id -> mutated.header(CorrelationIdFilter.HEADER, String.valueOf(id)));
            // El token NO viaja en el Reactor Context: quien lo tiene es el
            // resource server, que deja el Jwt autenticado en el contexto de
            // seguridad reactivo. Buscarlo en el Context era buscarlo donde
            // nunca estuvo: las llamadas entre servicios salian sin cabecera
            // Authorization, el destino respondia 401 y el origen lo traducia a
            // un 500 generico. Asi moria la apertura de cuenta.
            //
            // Si no hay contexto de seguridad (una tarea de fondo, por ejemplo),
            // .then() ejecuta igualmente la llamada, solo que sin token.
            var authorizationFromContext = reactor.core.publisher.Mono
                    .justOrEmpty(ctx.getOrEmpty(HttpHeaders.AUTHORIZATION))
                    .map(String::valueOf)
                    .filter(authorization -> !authorization.isBlank());
            var authorizationFromSecurity = ReactiveSecurityContextHolder.getContext()
                    .map(SecurityContext::getAuthentication)
                    .filter(a -> a instanceof JwtAuthenticationToken)
                    .map(a -> "Bearer " + ((JwtAuthenticationToken) a).getToken().getTokenValue());
            return authorizationFromContext.switchIfEmpty(authorizationFromSecurity)
                    .doOnNext(authorization -> mutated.header(HttpHeaders.AUTHORIZATION, authorization))
                    .then(reactor.core.publisher.Mono.defer(() -> next.exchange(mutated.build())));
        });
    }
}
