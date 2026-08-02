# FinBank — modernización incremental a microservicios

Solución ejecutable del Reto 5. Parte del monolito modular Spring Boot y aplica **Strangler Fig** en dos incrementos: primero extrae Notificaciones y después Transferencias, sin compartir bases de datos entre servicios.

La documentación formal del reto está en [`docs/Reto-5-Modernizacion-FinBank.docx`](docs/Reto-5.docx).

## Arquitectura implementada

```mermaid
flowchart LR
    C[Cliente] --> G[API Gateway :8080]
    G --> M[Monolito :8083\nAuth · Accounts · Audit]
    G --> T[Transfers :8082]
    G --> N[Notifications :8081]

    M --> MDB[(PostgreSQL\nmonolito)]
    T --> TDB[(PostgreSQL\ntransferencias)]
    N --> NDB[(PostgreSQL\nnotificaciones)]

    T <-->|CloudEvents| K[(Kafka)]
    M <-->|CloudEvents| K
    N <-->|CloudEvents| K

    G & M & T & N --> O[OpenTelemetry Collector]
    O --> Tempo
    G & M & T & N --> Prometheus
    G & M & T & N --> Promtail --> Loki
    Prometheus & Tempo & Loki --> Grafana
```

Responsabilidades:

| Componente | Responsabilidad | Persistencia |
|---|---|---|
| Gateway | Punto de entrada y enrutamiento del Strangler | — |
| Monolito modular | Autenticación, cuentas, saldo contable y auditoría | `modular_bank` |
| Notifications Service | Historial y creación idempotente de notificaciones | `notifications_db` |
| Transfers Service | API e historial de transferencias, estado e idempotencia HTTP | `transfers_db` |
| Kafka | Integración asíncrona, reintentos y DLT | log distribuido |

## Flujo de una transferencia

1. `POST /transfers` llega al Gateway y al nuevo servicio.
2. Transferencias persiste `PENDING` y el evento en su tabla **Outbox**, en la misma transacción.
3. Kafka entrega `finbank.transfer.requested.v1` al módulo Accounts del monolito.
4. Accounts bloquea ambas cuentas en orden estable, valida propiedad y saldo, y aplica débito/crédito en una sola transacción local.
5. El monolito publica `account.transfer-completed` o `account.transfer-rejected` mediante su Outbox.
6. Transferencias finaliza el estado y publica `transfer.completed` o `transfer.failed`.
7. Notificaciones y Auditoría consumen el resultado con tablas **Inbox** para evitar duplicados.

El encabezado `Idempotency-Key` evita repetir una solicitud HTTP. Los consumidores usan `event_id` único, reintentos exponenciales y Dead Letter Topics. El `traceparent` original se conserva durante todo el recorrido asíncrono.

## Estructura

```text
gateway/                 API Gateway
notifications-service/   Microservicio extraído en el incremento 1
transfers-service/       Microservicio extraído en el incremento 2
src/                     Monolito modular restante
event-contracts/         Contratos JSON Schema de CloudEvents
migration/               Backfill, verificación y contrato de datos
observability/           Prometheus, Tempo, Loki, Grafana y OTel
docs/                    Documento Word, fuente y diagramas
scripts/                 Construcción y demostración reproducible
```

## Requisitos

- Java 17 o superior
- Maven 3.6 o superior
- Docker Desktop con Docker Compose v2
- PowerShell 7 recomendado para los scripts

## Levantar toda la solución

Las imágenes de aplicación copian los JAR ya compilados. Desde la raíz:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\build-and-run.ps1
```

Equivalente manual:

```powershell
mvn clean package
mvn -f notifications-service/pom.xml clean package
mvn -f transfers-service/pom.xml clean package
mvn -f gateway/pom.xml clean package
docker compose -f docker-compose.yml up -d --build
```

Servicios disponibles:

| URL | Uso |
|---|---|
| http://localhost:8080 | API pública mediante Gateway |
| http://localhost:3000 | Grafana (`admin` / `admin`) |
| http://localhost:9090 | Prometheus |
| http://localhost:3200 | Tempo API |
| http://localhost:8081/actuator/health | Salud de Notificaciones |
| http://localhost:8082/actuator/health | Salud de Transferencias |
| http://localhost:8083/actuator/health | Salud del monolito |

Para ejecutar un recorrido funcional con usuarios, cuentas, saldo y transferencia:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\demo-e2e.ps1
```

Para detener la solución sin borrar sus datos:

```powershell
docker compose -f docker-compose.yml down
```

## Calidad y verificación

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\test-all.ps1
docker compose -f docker-compose.yml config --quiet
```

Las pruebas cubren atomicidad del movimiento contable, rechazo de auto-transferencias, creación de CloudEvents, idempotencia de Notificaciones y arranque del Gateway. Los contratos versionados están en `event-contracts/` y las migraciones de datos incluyen consultas de reconciliación antes del contrato definitivo.

## Seguridad y configuración

Las APIs públicas validan el JWT emitido por el monolito. La escritura HTTP interna de Notificaciones requiere `X-Internal-Service-Key`. Para ambientes reales deben definirse `JWT_SECRET` e `INTERNAL_SERVICE_KEY` mediante un gestor de secretos; los valores de Compose son exclusivamente locales.
