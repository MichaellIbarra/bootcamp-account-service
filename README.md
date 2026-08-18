# account-service

Cuentas, saldos, depósitos, retiros y movimientos

- **Puerto:** 8082
- **Base de datos:** `banco_account`
- **Paquete raíz:** `com.banco.account`

## Qué expone

Contrato: `src/main/resources/openapi/account-service.yaml`
Swagger UI local: http://localhost:8082/swagger-ui.html

## Qué consume

| Servicio | Para qué | Síncrono / evento |
|---|---|---|
| _completar_ | | |

## Qué publica

| Tópico | Cuándo | Payload |
|---|---|---|
| _completar_ | | |

## Reglas de negocio implementadas

| ID | Regla | Test |
|---|---|---|
| _completar_ | | |

## Cómo levantarlo

```bash
# local, contra infraestructura en Docker
mvn spring-boot:run -Dspring-boot.run.profiles=local

# dentro del compose
docker compose up -d account-service
docker compose logs -f account-service
```

## Tests

```bash
mvn verify        # unitarios + integración + Jacoco (mínimo 80%)
```
