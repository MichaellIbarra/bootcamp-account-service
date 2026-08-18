package com.banco.account.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Seguridad del servicio: resource server JWT sin estado.
 *
 * <p>Defensa en profundidad. El gateway ya valida el token antes de rutear, pero
 * un servicio de negocio no debe ser accesible sin token para quien alcance la
 * red interna saltandose el gateway.</p>
 *
 * <p>Tres decisiones que conviene entender antes de tocar este archivo:</p>
 *
 * <ul>
 *   <li><b>CSRF desactivado.</b> No es un descuido. CSRF protege sesiones con
 *       cookie, y esta API es sin estado y se autentica con un Bearer token que
 *       el navegador no adjunta solo. Con la proteccion activa (el default de
 *       Spring Security) todo POST respondia <b>403 "An expected CSRF token
 *       cannot be found"</b>, con un cuerpo de texto plano que ni siquiera
 *       seguia el formato ApiError del banco.</li>
 *   <li><b>Las rutas van sin el prefijo /api/v1.</b> La propiedad
 *       {@code spring.webflux.base-path} quita ese prefijo antes de que corra la
 *       cadena de WebFilter, y Spring Security es uno de esos filtros: cuando
 *       llega aqui, /api/v1/actuator/health ya se ve como /actuator/health.</li>
 *   <li><b>El decodificador se declara aqui explicitamente</b> en vez de
 *       confiar en la autoconfiguracion. Al declarar una cadena propia con
 *       {@code @EnableWebFluxSecurity}, la autoconfiguracion del resource server
 *       se retira y el arranque fallaba con <i>"No qualifying bean of type
 *       ReactiveJwtDecoder available"</i>. Declararlo cuesta cinco lineas y
 *       elimina esa dependencia implicita.</li>
 * </ul>
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    /** Secreto HS256 compartido con auth-service y el gateway. */
    private final String jwtSecret;

    /**
     * @param jwtSecret secreto de firma, inyectado desde la variable de entorno
     *                  JWT_SECRET a traves de la configuracion
     */
    public SecurityConfig(
            @Value("${spring.security.oauth2.resourceserver.jwt.secret-key:}") String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    /**
     * Cadena de seguridad reactiva del servicio.
     *
     * @param http constructor de la cadena
     * @return la cadena configurada como resource server sin estado
     */
    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(exchange -> exchange
                        // Sondas del orquestador y documentacion: publicas.
                        .pathMatchers("/actuator/**").permitAll()
                        .pathMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtDecoder(jwtDecoder())))
                .build();
    }

    /**
     * Decodificador HS256 construido con el secreto compartido.
     *
     * @return el decodificador reactivo de JWT
     * @throws IllegalStateException si el secreto no esta configurado; es
     *         preferible no arrancar a arrancar aceptando tokens sin verificar
     */
    @Bean
    public ReactiveJwtDecoder jwtDecoder() {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException(
                    "JWT_SECRET no esta definido. Debe ser el MISMO valor que usan "
                            + "auth-service y api-gateway: si los tres no coinciden, "
                            + "toda peticion autenticada responde 401.");
        }
        SecretKeySpec key = new SecretKeySpec(
                jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusReactiveJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }
}