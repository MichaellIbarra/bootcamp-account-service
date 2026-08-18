package com.banco.account;

import org.junit.jupiter.api.Test;

/**
 * Marcador. Los tests reales viven en:
 *  - application/usecase  → un test por regla RN-xx (ver referencia 09)
 *  - infrastructure/adapter/in/web → @WebFluxTest del contrato
 *  - IntegrationTestBase  → flujo completo con Testcontainers
 *
 * Evita @SpringBootTest vacío: levanta el contexto entero para no probar nada.
 */
class AccountServiceApplicationTests {

    @Test
    void placeholder() {
        // Reemplázame por el primer test de regla de negocio.
    }
}
