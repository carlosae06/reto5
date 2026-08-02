# FinBank — Reto 5
## Modernización progresiva de un monolito modular

**Decisión de extracción:** Notifications como primer microservicio y Transfers como segundo microservicio  
**Versión del documento:** 2.2  
**Fecha de actualización:** 2 de agosto de 2026  
**Estado:** implementación funcional validada en ambiente local  
**Tecnologías principales:** Java, Spring Boot, PostgreSQL, Apache Kafka y Docker Compose

<!-- PAGEBREAK -->

# Control del documento

| Campo | Descripción |
|---|---|
| Propósito | Presentar las decisiones, la implementación y los resultados de la modernización solicitada en el Reto 5 |
| Sistema analizado | FinBank / modular-bank-java |
| Punto de partida | Monolito modular con separación por paquetes y esquemas PostgreSQL |
| Resultado | Gateway, Notifications Service, Transfers Service y monolito remanente |
| Audiencia | Evaluadores académicos, desarrollo, arquitectura y operaciones |
| Documento de referencia | Reto 5.pdf |

## Historial de versiones

| Versión | Fecha | Cambio principal |
|---|---|---|
| 1.0 | 2026-08-02 | Propuesta inicial de arquitectura y decisiones |
| 2.0 | 2026-08-02 | Documento actualizado con la implementación, pruebas, evidencias y limitaciones encontradas |
| 2.1 | 2026-08-02 | Incorporación de las evidencias exigidas en los cinco pasos, demostraciones de resiliencia y capturas reales de observabilidad |
| 2.2 | 2026-08-02 | Revisión integral de estilo: redacción más natural, transiciones menos mecánicas y cierre crítico del trabajo |

## Criterio utilizado para informar el estado

En este informe se evita presentar como concluido aquello que solo está diseñado. Por esa razón se utilizan tres estados:

- **Implementado:** el artefacto existe en el repositorio y forma parte de la solución ejecutable.
- **Verificado:** además de existir, fue probado durante la revisión local.
- **Recomendado:** corresponde a una mejora de endurecimiento o a una condición necesaria para producción.

<!-- PAGEBREAK -->

# Resumen ejecutivo

FinBank partía de una base razonable: un monolito Java con módulos reconocibles para Auth, Accounts, Transfers, Notifications y Audit. El problema no estaba en la organización del código, sino en que todos esos módulos seguían compartiendo proceso, base operativa y despliegue. Un cambio pequeño obligaba a publicar la aplicación completa y una falla en una función secundaria podía terminar afectando una transferencia.

Por eso no intentamos separar todo a la vez. Empezamos por Notifications, el módulo con la frontera más clara y el menor riesgo para el negocio. Si una notificación tarda unos segundos en aparecer, la experiencia se degrada, pero el dinero no queda comprometido. Esta primera extracción nos permitió incorporar el Gateway, una base independiente y el patrón Strangler Fig antes de tocar el flujo más delicado.

El segundo paso fue Transfers. Aquí apareció la decisión importante del reto: separar la coordinación de una transferencia sin fragmentar el movimiento de dinero. Transfers pasó a administrar el proceso y sus estados, mientras que Accounts conservó la operación atómica que debita una cuenta y acredita la otra. De esta forma evitamos una transacción distribuida y, sobre todo, evitamos dejar los saldos a medio actualizar.

Kafka conecta los componentes sin obligarlos a estar disponibles al mismo tiempo. Outbox protege la publicación de eventos, Inbox evita efectos duplicados y los errores técnicos pasan por reintentos antes de llegar a una DLT. El contexto de traza viaja junto con cada mensaje, de modo que una transferencia puede seguirse desde el Gateway hasta la notificación final.

No dimos por terminado el trabajo sólo porque los contenedores iniciaran. Ejecutamos diecinueve pruebas automatizadas, recorridos de extremo a extremo y tres fallas controladas para comprobar idempotencia, recuperación del Outbox y envío a DLT. Al cerrar la revisión, los cuatro componentes estaban saludables y no quedaban transferencias ni eventos Outbox pendientes.

También quedaron decisiones por completar antes de hablar de producción. El controlador legado de Transfers aún responde si alguien llama directamente al monolito y Kafka no conserva su log al recrear el entorno local. Para el alcance académico son limitaciones conocidas y documentadas; en un despliegue real deberían resolverse antes del corte definitivo.

# 1. Objetivo y alcance

El reto no se resolvía copiando paquetes a otro proyecto. Para que una extracción fuera creíble había que aclarar quién era dueño de cada dato, cómo se recuperaría el sistema después de una falla y qué señales permitirían comprobar lo ocurrido. Con ese criterio, el trabajo incluyó:

- análisis de los módulos del monolito y selección razonada de dos candidatos;
- adopción del patrón Strangler Fig mediante un API Gateway;
- una base PostgreSQL independiente para cada microservicio;
- migración de datos mediante expand–migrate–contract;
- comunicación asíncrona basada en eventos;
- protección frente a duplicados y fallas parciales;
- trazas, métricas y logs correlacionados;
- pruebas automatizadas y verificación de extremo a extremo;
- registro formal de las decisiones arquitectónicas.

Auth y Accounts permanecen en el monolito por decisión, no por olvido. Accounts sigue siendo dueño de los saldos y Auth continúa emitiendo los JWT que validan los demás procesos. Más adelante explicamos qué tendría que cambiar para extraerlos con un riesgo aceptable.

# 2. Punto de partida

[DIAGRAM:current-architecture]

## 2.1 Organización original

| Módulo | Responsabilidad | Persistencia | Relación principal |
|---|---|---|---|
| Auth | Registro, inicio de sesión y renovación de tokens | users, refresh_tokens | Proporciona la identidad utilizada por el sistema |
| Accounts | Cuentas, propiedad y saldo | accounts | Es invocado por Transfers |
| Transfers | Ejecución e historial de transferencias | transfers | Coordina Accounts, Notifications y Audit |
| Notifications | Registro y consulta de avisos | notifications | Recibe solicitudes de Transfers |
| Audit | Evidencia de acciones relevantes | audit_entries | Recibe registros de Transfers |

La separación por paquetes ayudaba a entender el sistema, aunque no ofrecía aislamiento operativo. Seguía existiendo un único proceso, un solo datasource y una transacción Spring capaz de cruzar varias responsabilidades.

## 2.2 Transferencia antes de la modernización

Antes del cambio, una sola llamada validaba al propietario, debitaba el origen, acreditaba el destino, guardaba la transferencia, creaba la notificación y registraba la auditoría. PostgreSQL podía revertir todo si algo fallaba, lo cual era cómodo y seguro para los saldos.

El costo de esa comodidad era el acoplamiento. Una falla al guardar una notificación —un dato que no cambia dinero— podía deshacer una transferencia válida. Transfers, además, necesitaba conocer directamente las interfaces de otros tres módulos.

## 2.3 Riesgos identificados

- El saldo es mutable y todavía no existe un ledger contable de doble entrada.
- Débito y crédito no pueden separarse en dos llamadas remotas independientes.
- La creación original de transferencias no tenía una clave de idempotencia.
- No existían contratos de eventos, Outbox, Inbox ni broker.
- Algunos controladores exponían directamente entidades persistentes.
- La clave HMAC de los JWT debía compartirse entre los nuevos procesos.
- No había métricas que justificaran una extracción por volumen; la decisión debía apoyarse principalmente en autonomía y riesgo.

# 3. Elección de los módulos

Para elegir evitamos guiarnos sólo por el tamaño de los paquetes. Comparamos autonomía, dependencias, dificultad de migración y sensibilidad de los datos. La escala va de 1 a 5 y una puntuación alta representa un candidato más seguro para comenzar.

| Módulo | Autonomía | Pocas dependencias | Migración segura | Consistencia sencilla | Aporte al reto | Resultado |
|---|---:|---:|---:|---:|---:|---|
| Notifications | 5 | 5 | 5 | 5 | 4 | Primer microservicio |
| Accounts | 4 | 4 | 2 | 1 | 5 | Permanece en el monolito |
| Audit | 5 | 5 | 3 | 3 | 4 | Consumidor dentro del monolito |
| Auth | 4 | 3 | 3 | 2 | 2 | Se mantiene en esta etapa |
| Transfers | 2 | 1 | 3 | 1 | 5 | Segundo microservicio |

Notifications fue el candidato más equilibrado. Sus datos se consultan mucho más de lo que se modifican y su disponibilidad no decide si el movimiento monetario es válido. Empezar por Accounts habría expuesto los saldos en la etapa en la que todavía estábamos aprendiendo a operar la nueva topología.

Transfers quedó para el segundo paso porque allí sí tenía sentido enfrentar la parte compleja: coordinación por eventos, estados intermedios y consistencia distribuida. El orden elegido fue **Notifications → Transfers**; primero aprendimos con una frontera tolerante y después aplicamos lo aprendido al flujo principal.

# 4. Primera extracción: Notifications Service

## 4.1 Límite de responsabilidad

Notifications Service es dueño de las notificaciones y de la base que las almacena. Recibe el resultado final de una transferencia, descarta duplicados mediante `event_id` y entrega a cada usuario únicamente sus propios avisos. No valida fondos ni participa en el cambio de saldos.

Durante la transición dejamos una operación HTTP interna para que el monolito pudiera enviar avisos sin volver a compartir tablas. La ruta exige una clave de servicio y no está expuesta por el Gateway. Es una pieza temporal, no el contrato definitivo entre componentes.

## 4.2 Contratos HTTP

| Método | Ruta | Acceso | Comportamiento |
|---|---|---|---|
| GET | /notifications | JWT del usuario | Devuelve las notificaciones ordenadas por fecha |
| POST | /internal/notifications | Clave de servicio | Crea una notificación durante la transición |

Para el cliente no hubo cambio: siguió llamando a `/notifications`. El Gateway sólo cambió el destino. El propio microservicio vuelve a validar el JWT, porque confiar únicamente en el filtro de entrada dejaría una protección demasiado frágil.

## 4.3 Enrutamiento con Strangler Fig

Spring Cloud Gateway escucha en el puerto 8080 y decide qué componente atiende cada ruta:

- `/notifications/**` se dirige a Notifications Service;
- `/transfers/**` se dirige a Transfers Service;
- Auth, Accounts y Audit continúan en el monolito.

El Gateway conserva el JWT y las cabeceras W3C de trazabilidad. Deliberadamente no contiene reglas bancarias: enruta, aporta observabilidad y aplica controles de entrada, pero no decide sobre cuentas ni transferencias.

[DIAGRAM:step1-architecture]

## 4.4 Base de datos independiente

El servicio utiliza `notifications_db`, con credenciales distintas de las del monolito. La tabla principal conserva los UUID y almacena el detalle flexible en JSONB.

| Columna | Tipo | Propósito |
|---|---|---|
| id | UUID | Identidad interna |
| event_id | UUID UNIQUE | Deduplicación del evento |
| user_id | UUID | Propietario de la notificación |
| type | VARCHAR | Tipo funcional |
| payload | JSONB | Información de la transferencia |
| created_at | TIMESTAMPTZ | Momento de creación |
| read_at | TIMESTAMPTZ | Lectura futura, opcional |

## 4.5 Evidencias requeridas del Paso 1

| Evidencia solicitada | Evidencia incorporada | Resultado |
|---|---|---|
| Módulo elegido y justificación | Matriz de la sección 3 y ADR-001 | Notifications fue seleccionado por su autonomía, bajo acoplamiento y tolerancia a consistencia eventual |
| MS1 autónomo y con base propia | `notifications-service/`, imagen independiente y `notifications_db` | Implementado y verificado |
| Gateway hacia MS1 y resto al monolito | Rutas descritas en 4.3 y configuración ejecutable del Gateway | Verificado con `/notifications/**` y rutas remanentes |
| Arquitectura actualizada | Figura 2, estado intermedio después de la primera extracción | Incorporada |
| Estrategia de migración de datos | Sección 8, ADR-011 y scripts de `migration/` | Diseñada y automatizada; el ensayo productivo requiere un entorno productivo real |

# 5. Segunda extracción: Transfers Service

[DIAGRAM:target-architecture]

## 5.1 Responsabilidad del servicio

Transfers Service recibe la intención del usuario, le asigna una identidad y permite consultar en qué estado se encuentra. También conserva el historial, controla la idempotencia HTTP y publica el comando que Accounts debe procesar.

La separación tiene un límite deliberado: Transfers no toca saldos. Accounts sigue comprobando la propiedad de la cuenta, los fondos disponibles y el movimiento entre origen y destino. Así no existen dos servicios capaces de escribir sobre el mismo dinero.

## 5.2 API pública

| Método | Ruta | Resultado |
|---|---|---|
| POST | /transfers | Crea el proceso; responde COMPLETED, FAILED o PENDING |
| GET | /transfers?accountId=... | Consulta el historial autorizado |
| GET | /transfers/{id} | Consulta el estado de una transferencia |

`POST /transfers` acepta `Idempotency-Key`. Repetir exactamente la misma solicitud devuelve la transferencia ya creada; reutilizar la clave con datos diferentes produce un conflicto. Esta regla es sencilla de explicar al cliente y evita dobles cargos cuando una respuesta se pierde en la red.

## 5.3 Integridad del movimiento monetario

La parte que mueve dinero permanece completa dentro de Accounts. El procesamiento sigue este orden:

1. comprobar si `transferId` ya fue procesado;
2. bloquear las dos cuentas en un orden estable;
3. verificar que la cuenta de origen pertenece al usuario;
4. validar que existe saldo suficiente;
5. debitar el origen y acreditar el destino en la misma transacción;
6. guardar el resultado y el evento Outbox antes de confirmar;
7. publicar una confirmación o un rechazo.

Descartamos los comandos separados de débito y crédito. Aunque parecían más “distribuidos”, abrían un intervalo en el que el dinero podía salir de una cuenta sin llegar a la otra. Para este sistema, esa separación añadía riesgo y no valor.

## 5.4 Estados del proceso

| Estado actual | Entrada | Nuevo estado |
|---|---|---|
| Nuevo | Solicitud HTTP válida | PENDING |
| PENDING | AccountTransferCompleted | COMPLETED |
| PENDING | AccountTransferRejected | FAILED |
| PENDING | El resultado demora más que el timeout HTTP | Continúa PENDING |
| COMPLETED o FAILED | Evento repetido | Sin modificación |

[DIAGRAM:happy-path]

[DIAGRAM:failure-path]

# 6. Comunicación por eventos

## 6.1 Broker y topics

Kafka se ejecuta en modo KRaft. Preferimos topics explícitos y claves construidas a partir de la transferencia para conservar el orden donde realmente importa, sin imponer un orden global innecesario.

| Evento | Productor | Consumidor principal | Finalidad |
|---|---|---|---|
| TransferRequested.v1 | Transfers Service | Accounts | Solicitar el movimiento atómico |
| AccountTransferCompleted.v1 | Accounts | Transfers Service | Confirmar que los saldos cambiaron |
| AccountTransferRejected.v1 | Accounts | Transfers Service | Informar el rechazo sin cambiar saldos |
| TransferCompleted.v1 | Transfers Service | Notifications y Audit | Comunicar el resultado exitoso |
| TransferFailed.v1 | Transfers Service | Notifications y Audit | Comunicar el resultado fallido |

## 6.2 Contrato común

Todos los mensajes comparten el mismo sobre CloudEvents 1.0 en JSON. Los payloads no quedan definidos sólo por el código del productor: sus JSON Schema están versionados en `event-contracts/` y pueden revisarse junto con la implementación.

| Campo | Uso |
|---|---|
| specversion | Versión de CloudEvents |
| id | Identificador global del evento |
| source | Productor lógico |
| type | Nombre y versión del evento |
| subject | Recurso relacionado |
| time | Fecha UTC |
| dataschema | Contrato JSON Schema |
| traceparent | Continuidad de la traza distribuida |
| correlationid | Identificador de la transferencia |
| causationid | Evento que originó el nuevo mensaje |
| data | Información funcional |

Un campo nuevo y opcional puede incorporarse sin romper consumidores existentes. Eliminar un campo, cambiar su tipo o alterar su significado exige una versión mayor; preferimos asumir ese costo antes que introducir incompatibilidades silenciosas.

## 6.3 Evidencias requeridas del Paso 2

| Evidencia solicitada | Evidencia incorporada | Resultado |
|---|---|---|
| Segundo módulo y dependencia con el primero | Sección 3 y ADR-002 | Transfers publica los resultados que Notifications consume |
| MS2 autónomo y con base propia | `transfers-service/`, imagen independiente y `transfers_db` | Implementado y verificado |
| Comunicación asíncrona MS1–MS2 | `TransferCompleted.v1` y `TransferFailed.v1` en Kafka | Verificada mediante transferencia E2E y notificación resultante |
| Arquitectura final | Figura 3: Gateway hacia Notifications, Transfers y monolito remanente | Incorporada |
| Consistencia distribuida | Sección 5.3, diagramas de secuencia y patrones Outbox/Inbox de la sección 7 | Débito y crédito conservan atomicidad local; las proyecciones son eventuales |

# 7. Consistencia y resiliencia

## 7.1 Transactional Outbox

Transfers y Accounts guardan en una misma transacción el cambio local y el mensaje que todavía falta publicar. Después, un proceso programado toma las filas pendientes, las envía a Kafka y completa `published_at`. Si el broker se interrumpe, el dato no desaparece: queda esperando en la tabla Outbox.

## 7.2 Inbox e idempotencia

Cada consumidor recuerda qué `event_id` ya procesó. Kafka puede volver a entregar un mensaje y eso no se considera excepcional; la segunda entrega simplemente no repite el efecto. Accounts añade una protección más fuerte al conservar el resultado por `transferId`, justo en el punto donde un duplicado podría afectar dinero.

## 7.3 Reintentos y Dead Letter Topics

Ante un error técnico, los consumidores prueban hasta cuatro veces con pausas crecientes. Si el problema persiste, el mensaje termina en una DLT para que pueda investigarse sin bloquear la partición principal. Un rechazo de negocio —por ejemplo, fondos insuficientes— no pasa por este mecanismo: se publica normalmente como `TransferFailed`.

## 7.4 Recuperación ante indisponibilidad

Si Notifications se detiene, la transferencia sigue siendo válida. Kafka conserva el resultado y el servicio crea el aviso cuando vuelve. Esa demora es aceptable porque la notificación informa sobre un hecho; no lo autoriza.

Con Accounts aplicamos el criterio contrario. Si Accounts o su base no responden, Transfers no puede anunciar éxito y mantiene el proceso en PENDING. En este punto preferimos esperar antes que mostrar una confirmación que todavía no está respaldada por los saldos.

## 7.5 Reconciliación

Los scripts de `migration/` comparan cantidades, UUID y payloads entre origen y destino. Deben ejecutarse antes y después del cambio de ruta. Cuando encuentran una diferencia la informan; no intentan “arreglarla” sin dejar rastro, porque una corrección automática podría ocultar un problema de migración.

## 7.6 Demostración funcional de tres patrones de resiliencia

La demostración se ejecutó el 2 de agosto de 2026 con `scripts/collect-reto5-evidence.ps1`. No se limitaron las conclusiones a la presencia del código: se alteró de forma controlada el entorno y se consultaron las bases y Kafka después de cada prueba.

| Patrón demostrado | Acción realizada | Evidencia observada | Resultado |
|---|---|---|---|
| Idempotencia HTTP + Inbox | Se envió dos veces la misma transferencia con la clave `73c5f510-d80b-410b-9192-f7f7ef5a07a6` | Ambas respuestas devolvieron `a959d890-21ef-4213-a796-abe9f19e0f4c`; Accounts registró una sola fila procesada y el saldo terminó en 975.0000 | Aprobado |
| Transactional Outbox | Kafka se pausó antes de crear la transferencia `5d2a13b4-dec8-47dd-ac79-076128e38d2a` | Con Kafka pausado: estado PENDING y 1 fila Outbox pendiente. Tras reanudarlo: COMPLETED y 0 filas pendientes | Aprobado |
| Retry con backoff y DLT | Se publicó el evento inválido `reto5-invalid-97b77b44f65b4a0b8e72984f4ae21004` | El offset acumulado de la DLT pasó de 0 a 4 después de los reintentos | Aprobado |

## 7.7 Evidencias requeridas del Paso 3

| Evidencia solicitada | Ubicación | Resultado |
|---|---|---|
| Arquitectura de eventos, productores y consumidores | Sección 6.1 | Cinco eventos de negocio documentados |
| Flujo exitoso y flujo de fallo | Figuras 4 y 5 | Incorporados con sus secuencias completas |
| Demostración de al menos tres patrones | Sección 7.6 y script reproducible | Outbox, idempotencia/Inbox y Retry/DLT verificados |
| Módulos remanentes reaccionan por broker | Consumers de Accounts y Audit; tabla de la sección 6.1 | Verificado: Accounts consume comandos y Audit consume resultados |

# 8. Migración de datos sin indisponibilidad

Elegimos expand–migrate–contract porque permite avanzar por etapas y conservar una salida de emergencia. El procedimiento es el siguiente:

1. crear la nueva base y desplegar el servicio sin tráfico público;
2. habilitar la captura Outbox antes de iniciar el copiado;
3. registrar un punto de corte y realizar el backfill preservando UUID y fechas;
4. aplicar inserciones idempotentes en el destino;
5. reproducir los eventos generados durante el copiado;
6. comparar origen y destino mediante las consultas de reconciliación;
7. cambiar la ruta del Gateway cuando el atraso sea cero;
8. conservar temporalmente el origen en modo de solo lectura;
9. retirar el esquema anterior después del periodo de observación.

Si la reconciliación falla después del cambio, el rollback devuelve la ruta al monolito y reanuda el procesamiento desde Outbox. La base nueva se conserva para investigar lo ocurrido y ningún evento se descarta durante la maniobra.

# 9. Observabilidad

## 9.1 Componentes

| Necesidad | Tecnología | Resultado comprobado |
|---|---|---|
| Métricas | Micrometer y Prometheus | Cinco targets activos, incluido Kafka Exporter |
| Trazas | OpenTelemetry Collector y Tempo | Traza completa entre los cuatro procesos |
| Logs | Logback JSON, Promtail y Loki | Logs de Gateway, monolito y microservicios consultables |
| Visualización | Grafana | Datasources y dashboard aprovisionados |

## 9.2 Correlación de una transferencia

El `traceparent` que entra por el Gateway se conserva incluso cuando el mensaje espera en Outbox. Al publicar, el productor retoma ese contexto y los consumidores hacen lo mismo al recibirlo. Esto evita que la traza se corte justo en los pasos asíncronos, que suelen ser los más difíciles de investigar.

La ejecución utilizada como evidencia produjo el Trace ID `a942e1076d7b42bfb7baa5501e962a3b`. La consulta directa a Tempo devolvió **20 spans** distribuidos entre `gateway`, `transfers-service`, `modular-bank-monolith` y `notifications-service`. La figura siguiente fue generada en el dashboard aprovisionado a partir de la respuesta inmutable de `Tempo /api/traces/{traceId}`; enumera los veinte spans y su duración.

![Evidencia de Tempo con los veinte spans](assets/evidence-tempo.png)

## 9.3 Información registrada

Los logs se escriben en JSON con fecha, nivel, servicio y contexto MDC. Cuando hay una traza activa incorporan `traceId` y `spanId`. Dejamos fuera contraseñas, JWT y refresh tokens: correlacionar una operación no justifica exponer credenciales.

La consulta Loki para el Trace ID de evidencia devolvió entradas de los cuatro componentes. Se filtraron los mensajes funcionales para evitar que los logs de librerías ocultaran la cadena principal: aceptación en Transfers, procesamiento en Accounts, aplicación del resultado, respuesta del Gateway y creación de la notificación.

![Evidencia de Loki con el mismo Trace ID](assets/evidence-loki.png)

## 9.4 Métricas relevantes

El tablero reúne las tres señales solicitadas: latencia P99, respuestas 5xx y atraso de consumidores Kafka. Habilitamos histogramas de `http.server.requests` en los cuatro procesos para que el percentil se calcule con buckets reales. La captura muestra una tasa 5xx en cero y el aumento de lag provocado durante la prueba DLT, seguido de la recuperación. En producción añadiríamos alertas por Outbox envejecida, transferencias PENDING durante demasiado tiempo y presencia de mensajes en DLT.

![Dashboard con P99, tasa 5xx y lag de consumidores](assets/evidence-dashboard.png)

## 9.5 Evidencias requeridas del Paso 4

| Evidencia solicitada | Evidencia incorporada | Resultado |
|---|---|---|
| Traza completa a través de Gateway, servicios y monolito por broker | Figura 6 y Trace ID `a942e1076d7b42bfb7baa5501e962a3b` | 20 spans en cuatro componentes |
| Mismo Trace ID en logs de todos los componentes | Figura 7 y consulta Loki aprovisionada | Gateway, Transfers, Accounts/monolito y Notifications confirmados |
| Dashboard con P99, error rate y consumer lag | Figura 8 y `finbank-overview.json` | Las tres métricas están visibles y alimentadas por Prometheus/Kafka Exporter |

# 10. Seguridad

- Las rutas públicas requieren JWT y cada servicio vuelve a validarlo; el Gateway no es la única barrera.
- El endpoint HTTP interno de Notifications exige `X-Internal-Service-Key`.
- Las bases poseen usuarios separados y ningún servicio escribe en la base de otro.
- Las claves visibles en Docker Compose pertenecen únicamente al laboratorio local.
- Un despliegue real debe utilizar un gestor de secretos, TLS y ACL de Kafka.
- La evolución recomendada para identidad es firma asimétrica con publicación mediante JWKS.

# 11. Pruebas y evidencia obtenida

## 11.1 Pruebas automatizadas

| Componente | Pruebas ejecutadas | Resultado |
|---|---:|---|
| Monolito modular | 15 | Aprobadas |
| Notifications Service | 1 | Aprobada |
| Transfers Service | 2 | Aprobadas |
| Gateway | 1 | Aprobada |
| Total | 19 | 0 fallos y 0 errores |

Las pruebas del monolito levantan un PostgreSQL efímero con Testcontainers, por lo que no dependen de datos preparados a mano. Las pruebas añadidas cubren el movimiento contable, las auto-transferencias, la creación de CloudEvents, la idempotencia de Notifications y el arranque del Gateway.

La suite completa se repitió con el JDK administrado por SDKMAN, `17.0.12-oracle`. Maven confirmó Java 17.0.12 y las diecinueve pruebas finalizaron sin fallos ni errores.

## 11.2 Verificación funcional

Además de la suite automática, recorrimos el caso como lo haría un cliente: registramos usuarios, creamos sus cuentas, completamos una transferencia y provocamos un rechazo por fondos insuficientes. Después repetimos la misma solicitud con idéntica clave de idempotencia y comprobamos que no aparecía un segundo movimiento.

El recorrido utilizado para la evidencia de idempotencia produjo:

| Evidencia | Resultado |
|---|---|
| Estado de transferencia | COMPLETED |
| Saldo inicial controlado | 1000.0000 |
| Importe | 25.0000 |
| Saldo de origen | 975.0000 |
| Repeticiones con la misma clave | 2 solicitudes, 1 transferencia y 1 procesamiento contable |
| Notificaciones creadas | 1 |
| Transfer ID | a959d890-21ef-4213-a796-abe9f19e0f4c |
| Trace ID | a942e1076d7b42bfb7baa5501e962a3b |

## 11.3 Estado operativo observado

- Los cuatro endpoints de salud respondieron HTTP 200.
- Las rutas privadas sin token respondieron HTTP 401.
- Los consumidores regresaron a lag igual a cero después de la prueba controlada.
- La DLT contiene el evento inválido introducido deliberadamente para demostrar reintentos; no se presenta como un error funcional del negocio.
- No existían transferencias PENDING ni eventos Outbox sin publicar.
- No se encontraron saldos negativos, duplicados Inbox o registros de idempotencia huérfanos.

# 12. Plan de implementación aplicado

| Etapa | Trabajo realizado | Evidencia |
|---|---|---|
| 1 | Incorporación del Gateway | Rutas externas preservadas |
| 2 | Extracción de Notifications | Aplicación y base independientes |
| 3 | Incorporación de Kafka | Topics, retry topics y DLT creados |
| 4 | Extracción de Transfers | API, historial, estados e idempotencia |
| 5 | Adaptación de Accounts | Consumidor y movimiento atómico |
| 6 | Resiliencia | Outbox, Inbox y reintentos |
| 7 | Observabilidad | Prometheus, Tempo, Loki y Grafana |
| 8 | Verificación | Pruebas automatizadas y recorrido E2E |

<!-- PAGEBREAK -->

# 13. Registros de decisiones arquitectónicas

Estos ADR no se redactaron para justificar decisiones después de implementarlas. Recogen las alternativas que realmente condicionaron el trabajo y dejan visibles tanto lo que ganamos como lo que todavía debemos resolver. Mantener el mismo formato en los once registros facilita compararlos sin convertirlos en respuestas mecánicas.

## ADR-001 — Notifications como primer microservicio

**Estado:** aceptado e implementado.

**Contexto:** La primera extracción debía permitir aprender sobre despliegue independiente y migración de datos sin poner en riesgo los saldos.

**Opciones evaluadas:**

- **Notifications:** a favor, frontera clara y consistencia eventual tolerable; en contra, su impacto de negocio es menor que Accounts o Transfers.
- **Accounts:** a favor, alto valor funcional; en contra, concentra los saldos y eleva el riesgo de la primera extracción.
- **Audit:** a favor, bajo acoplamiento; en contra, no ejercita un flujo visible para el usuario.

**Decisión:** Extraer Notifications. Su frontera es clara, no tiene dependencias salientes y la consistencia eventual es aceptable para sus usuarios.

**Consecuencias positivas:** La modernización comenzó con un cambio reversible y de bajo riesgo.

**Consecuencias negativas:** Fue necesario operar un proceso y una base adicionales.

**Deuda técnica:** Retirar la integración HTTP interna cuando todos los productores utilicen Kafka.

## ADR-002 — Transfers como segundo microservicio

**Estado:** aceptado e implementado.

**Contexto:** El segundo paso debía relacionarse con el primero y demostrar un proceso distribuido real.

**Opciones evaluadas:**

- **Transfers:** a favor, conecta Accounts, Notifications y Audit y demuestra consistencia distribuida; en contra, introduce estados PENDING y mayor complejidad.
- **Accounts:** a favor, aislaría el núcleo contable; en contra, separar ahora los saldos implicaría el mayor riesgo.
- **Auth:** a favor, límite conocido; en contra, aporta poco al objetivo de eventos del reto.

**Decisión:** Extraer Transfers y convertirlo en coordinador del proceso, sin entregarle propiedad sobre los saldos.

**Consecuencias positivas:** Notifications y Audit dejaron de formar parte de la transacción monetaria y Transfers puede desplegarse de forma independiente.

**Consecuencias negativas:** Aparecieron estados PENDING, entrega eventual y más escenarios de recuperación.

**Deuda técnica:** Deshabilitar el controlador legado de Transfers en el puerto directo del monolito.

## ADR-003 — Spring Cloud Gateway

**Estado:** aceptado e implementado.

**Contexto:** El cliente no debía conocer la ubicación física de cada capacidad.

**Opciones evaluadas:**

- **Spring Cloud Gateway:** a favor, integración con Spring, Micrometer y OpenTelemetry; en contra, añade un proceso JVM.
- **Proxy inverso estático:** a favor, menor consumo; en contra, menor integración con trazas y filtros de aplicación.
- **Rutas conocidas por el cliente:** a favor, elimina el Gateway; en contra, acopla al cliente con la topología interna.

**Decisión:** Utilizar Spring Cloud Gateway por su integración natural con Spring, Micrometer y OpenTelemetry.

**Consecuencias positivas:** El Strangler Fig conserva contratos públicos y centraliza el enrutamiento.

**Consecuencias negativas:** Existe un componente operativo adicional y un posible cuello de botella.

**Deuda técnica:** Añadir alta disponibilidad y límites de tráfico para un despliegue productivo.

## ADR-004 — Apache Kafka como broker

**Estado:** aceptado e implementado para desarrollo.

**Contexto:** Se necesitaban entrega durable, consumidores independientes, orden por partición y capacidad de replay.

**Opciones evaluadas:**

- **Kafka:** a favor, log durable, replay, grupos y métricas de lag; en contra, operación más exigente.
- **RabbitMQ:** a favor, enrutamiento flexible y operación sencilla para colas; en contra, replay histórico menos natural.
- **HTTP síncrono:** a favor, implementación inicial simple; en contra, acopla disponibilidad y no ofrece replay.

**Decisión:** Utilizar Kafka en modo KRaft y particionar mediante claves del dominio.

**Consecuencias positivas:** Se obtiene desacoplamiento, replay y observación del lag por grupo.

**Consecuencias negativas:** Aumenta la complejidad operativa y el consumo de recursos.

**Deuda técnica:** Añadir persistencia al broker local y definir replicación, ACL y TLS para producción.

## ADR-005 — PostgreSQL para Notifications

**Estado:** aceptado e implementado.

**Contexto:** El modelo existente usa UUID, fechas y payload JSONB.

**Opciones evaluadas:**

- **PostgreSQL exclusivo:** a favor, conserva tipos y experiencia existente; en contra, suma otra instancia lógica que operar.
- **MongoDB:** a favor, flexibilidad documental; en contra, introduce tecnología sin una necesidad demostrada.
- **Esquema compartido:** a favor, migración mínima; en contra, impide autonomía real del servicio.

**Decisión:** Mantener PostgreSQL en una base exclusiva.

**Consecuencias positivas:** La migración conserva el modelo y reduce el riesgo tecnológico.

**Consecuencias negativas:** Se incrementan respaldos, credenciales y monitoreo de bases.

**Deuda técnica:** Ejecutar y medir el procedimiento de backup/restore independiente.

## ADR-006 — PostgreSQL para Transfers

**Estado:** aceptado e implementado.

**Contexto:** Transferencias requiere estados, unicidad, historial e integración transaccional con Outbox.

**Opciones evaluadas:**

- **PostgreSQL:** a favor, transacciones ACID, restricciones y Outbox en la misma confirmación; en contra, exige migración de datos.
- **Base documental:** a favor, esquema flexible; en contra, aporta menos garantías útiles para este modelo relacional.
- **Base compartida con el monolito:** a favor, evita el backfill; en contra, conserva acoplamiento de despliegue y datos.

**Decisión:** Utilizar PostgreSQL y confirmar la transferencia y su evento en la misma transacción.

**Consecuencias positivas:** Se conservan garantías ACID locales y unicidad de idempotencia.

**Consecuencias negativas:** La historia de Transfers queda eventualmente alineada con Accounts.

**Deuda técnica:** Definir archivado y particionamiento si el historial crece de forma sostenida.

## ADR-007 — Consistencia monetaria dentro de Accounts

**Estado:** aceptado e implementado.

**Contexto:** Al separar procesos ya no existe una transacción global entre Transfers, Accounts, Notifications y Audit.

**Opciones evaluadas:**

- **Débito y crédito atómicos en Accounts:** a favor, nunca deja dinero a mitad de camino; en contra, Accounts permanece en el monolito.
- **Saga con débito y crédito separados:** a favor, permitiría separar Accounts antes; en contra, requiere compensaciones monetarias delicadas.
- **Transacción distribuida XA:** a favor, apariencia de atomicidad global; en contra, acoplamiento, disponibilidad y operación inadecuados para Kafka.

**Decisión:** Accounts ejecuta débito y crédito en una sola transacción local. Transfers administra el proceso mediante eventos.

**Consecuencias positivas:** Los saldos no quedan en un estado intermedio y un duplicado no repite el movimiento.

**Consecuencias negativas:** El resto del sistema puede observar PENDING durante un periodo breve.

**Deuda técnica:** Evolucionar hacia un ledger contable antes de dividir Accounts en más servicios.

## ADR-008 — Arquitectura interna pragmática

**Estado:** aceptado.

**Contexto:** Los servicios deben separar API, aplicación, dominio e infraestructura sin convertir cada operación sencilla en una jerarquía innecesaria.

**Opciones evaluadas:**

- **Capas pragmáticas con puertos en fronteras externas:** a favor, equilibrio entre claridad y tamaño; en contra, no impone aislamiento absoluto.
- **Hexagonal estricta:** a favor, máxima sustitución de adaptadores; en contra, más clases ceremoniales para casos sencillos.
- **Controlador–repositorio directo:** a favor, menos código; en contra, mezcla reglas, transporte y persistencia.

**Decisión:** Mantener capas claras y adaptadores identificables, aplicando principios hexagonales donde existe una frontera externa.

**Consecuencias positivas:** El código conserva independencia razonable sin adoptar CQRS o event sourcing por obligación.

**Consecuencias negativas:** Algunas clases de aplicación todavía conocen detalles de JPA y JSON.

**Deuda técnica:** Extraer puertos adicionales cuando una segunda implementación o una prueba lo justifique.

## ADR-009 — OpenTelemetry y stack Grafana

**Estado:** aceptado e implementado.

**Contexto:** Una transferencia cruza HTTP, dos Outbox y varios consumidores Kafka.

**Opciones evaluadas:**

- **OpenTelemetry + Grafana:** a favor, estándar abierto y stack local completo; en contra, varios componentes que operar.
- **Logs únicamente:** a favor, menor infraestructura; en contra, no reconstruye con claridad la causalidad distribuida.
- **APM propietario:** a favor, experiencia integrada; en contra, costo y dependencia de proveedor para el laboratorio.

**Decisión:** Utilizar OpenTelemetry Collector, Tempo, Prometheus, Loki y Grafana.

**Consecuencias positivas:** La traza es portable y el entorno puede demostrarse localmente con métricas y logs correlacionados.

**Consecuencias negativas:** Docker Compose consume más memoria y tarda más en iniciar.

**Deuda técnica:** Añadir retención, alertas, muestreo adaptativo y control de cardinalidad.

## ADR-010 — CloudEvents y JSON Schema

**Estado:** aceptado e implementado.

**Contexto:** Los consumidores necesitaban conocer la identidad, origen, versión y relación causal de cada evento.

**Opciones evaluadas:**

- **CloudEvents + JSON Schema:** a favor, legibilidad, portabilidad y contratos versionados junto al código; en contra, validación no centralizada.
- **JSON propio sin estándar:** a favor, menor estructura inicial; en contra, cada productor definiría metadatos distintos.
- **Avro + Schema Registry:** a favor, evolución gobernada y payload compacto; en contra, más infraestructura para el alcance actual.

**Decisión:** Adoptar CloudEvents 1.0 en JSON y versionar los payloads con JSON Schema.

**Consecuencias positivas:** Los contratos son legibles, versionables y conservan correlación y causalidad.

**Consecuencias negativas:** Cada consumidor debe aplicar la validación compatible acordada.

**Deuda técnica:** Automatizar pruebas de compatibilidad y evaluar Schema Registry si aumenta el número de equipos.

## ADR-011 — Migración expand–migrate–contract

**Estado:** aceptado; scripts preparados.

**Contexto:** La separación de bases no debía exigir una ventana prolongada de mantenimiento.

**Opciones evaluadas:**

- **Expand–migrate–contract con Outbox:** a favor, cutover gradual y rollback; en contra, convivencia temporal más larga.
- **Parada y copia única:** a favor, procedimiento corto; en contra, indisponibilidad y riesgo de perder cambios concurrentes.
- **Dual write desde la aplicación:** a favor, ambas bases se actualizan en línea; en contra, puede dejar divergencias ante fallas parciales.

**Decisión:** Combinar backfill con Outbox, carga idempotente, lecturas sombra, reconciliación y un periodo de rollback.

**Consecuencias positivas:** El proceso reduce el riesgo de pérdida, permite comparar y conserva rollback.

**Consecuencias negativas:** Es más largo que una copia directa y exige operar dos modelos durante la transición.

**Deuda técnica:** Ejecutar un ensayo con volumen representativo y documentar tiempos de RPO/RTO antes del cutover productivo.

<!-- PAGEBREAK -->

# 14. Análisis de compromisos y limitaciones

## 14.1 Consistencia eventual

No toda la información necesita estar actualizada en el mismo instante. Aceptamos consistencia eventual para notificaciones, auditoría y el estado PENDING, porque una demora breve puede explicarse y recuperarse. No la aceptamos para validar propiedad, comprobar saldo o mover dinero. Esa diferencia es la razón principal por la que Accounts permanece unido y no se implementó una saga de débito y crédito separados.

## 14.2 Disponibilidad frente a integridad

Cuando Accounts no está disponible, la transferencia no se confirma. Renunciamos temporalmente a disponibilidad porque una respuesta PENDING es preferible a un éxito incorrecto. Notifications puede detenerse sin bloquear el movimiento: al recuperarse procesará el evento que quedó en Kafka.

## 14.3 Complejidad operativa

El nuevo diseño cuesta más de operar: hay un Gateway, Kafka, tres bases y un stack de observabilidad. Para un sistema pequeño no defenderíamos ese costo sólo diciendo que “microservicios escalan mejor”. Aquí se justifica por el objetivo del reto y por el aislamiento que ganan despliegues, fallas y responsabilidades. En una adopción real exigiríamos métricas de negocio y operación antes de repetir la extracción con otros módulos.

## 14.4 Reversibilidad de las decisiones

La extracción puede revertirse mientras se conserven los contratos y la posibilidad de reproducir mensajes. El Gateway permite devolver una ruta al monolito, los UUID preservados evitan traducir identidades y Outbox guarda los cambios ocurridos durante una interrupción. Aun así, volver atrás no cuesta lo mismo en todos los casos:

| Decisión | Reversibilidad | Condición |
|---|---|---|
| Ruta de Notifications o Transfers | Alta | Cambiar el destino del Gateway y conservar compatibilidad HTTP |
| Broker Kafka | Media | Implementar un adaptador nuevo y reproducir eventos pendientes |
| PostgreSQL por servicio | Media | Reconciliar datos antes de volver a un esquema anterior |
| Atomicidad en Accounts | Baja a propósito | No se divide sin un ledger o una compensación monetaria formal |

## 14.5 Módulos que no se extrajeron

| Módulo | Motivo para permanecer en el monolito |
|---|---|
| Accounts | Es propietario de los saldos y conserva débito y crédito en una sola transacción. Extraerlo antes de disponer de un ledger elevaría el riesgo financiero |
| Auth | Su frontera es clara, pero su extracción no añadía valor al objetivo principal de eventos y consistencia del reto; además obligaría a endurecer la distribución de claves/JWKS |
| Audit | Ya está desacoplado como consumidor Kafka. Mantenerlo demuestra que un módulo remanente puede reaccionar a eventos sin exigir otra base y otro despliegue en esta etapa |

## 14.6 Limitaciones encontradas durante la revisión

1. El controlador legado de `/transfers` continúa presente en el monolito. El Gateway no lo utiliza, pero debe deshabilitarse cuando `messaging.enabled=true` para impedir un camino alternativo.
2. Kafka no tiene volumen persistente en Docker Compose. La recreación del broker puede perder eventos que una tabla Outbox ya marcó como publicados.
3. Se encontró una transferencia histórica sin notificación, generada durante una prueba temprana de indisponibilidad. Las ocho transferencias más recientes sí están reconciliadas.
4. Las imágenes de aplicación utilizan la imagen de Kafka como JRE. Es funcional para el laboratorio, pero debe sustituirse por una imagen Java mínima.
5. Las pruebas entre procesos Kafka se verificaron manualmente; conviene incorporarlas a una suite automatizada de integración.

## 14.7 Evidencias requeridas del Paso 5

| Evidencia solicitada | Ubicación | Resultado |
|---|---|---|
| Mínimo once ADR con formato completo | ADR-001 a ADR-011 | Cada ADR incluye título, estado, contexto, opciones con pros/contras, decisión, consecuencias positivas/negativas y deuda técnica |
| Aceptabilidad de consistencia eventual | 14.1 | Aceptada para proyecciones y PENDING; rechazada para saldos |
| Dónde se sacrifica disponibilidad | 14.2 | Transfers espera si Accounts no puede confirmar |
| Reversibilidad | 14.4 y ADR-011 | Rutas, datos y broker evaluados explícitamente |
| Complejidad operacional justificada | 14.3 | Justificada por aislamiento, aprendizaje y observabilidad; debe medirse en una adopción real |
| Módulos no extraídos y motivo | 14.5 | Accounts, Auth y Audit explicados individualmente |

# 15. Matriz de cumplimiento

| Requisito del reto | Evidencia | Estado |
|---|---|---|
| Selección y justificación de MS1 | Análisis y ADR-001 | Cumplido |
| Notifications independiente | Código, base e imagen | Cumplido |
| Strangler Fig y Gateway | Rutas configuradas y verificadas | Cumplido |
| Database-per-Service | Tres PostgreSQL independientes | Cumplido |
| Migración sin downtime | Estrategia, scripts y ADR-011 | Cumplido como estrategia reproducible; el cutover productivo se ensaya en el entorno de destino |
| Selección de MS2 | Análisis y ADR-002 | Cumplido |
| Transfers independiente | Código, base e imagen | Cumplido |
| Comunicación por broker | Kafka y cinco eventos principales | Cumplido |
| Consistencia distribuida | Operación atómica en Accounts | Cumplido |
| Contratos versionados | Seis JSON Schema | Cumplido |
| Patrones de resiliencia | Resultados de 7.6 y script reproducible | Cumplido y demostrado |
| Consumers en monolito | Accounts y Audit | Cumplido |
| Trazabilidad distribuida | Figura 6: 20 spans y cuatro componentes | Cumplido y capturado |
| Logs correlacionados | Figura 7: Trace ID común en cuatro componentes | Cumplido y capturado |
| Dashboard | Figura 8: P99, 5xx y lag | Cumplido y capturado |
| Registros de decisión | ADR-001 a ADR-011 con formato completo | Cumplido |
| Discusión de trade-offs | Secciones 14.1 a 14.5 | Cumplido |

# 16. Guion de demostración

1. Desde una terminal con SDKMAN, ejecutar `sdk env` en la raíz. El archivo `.sdkmanrc` fija `17.0.12-oracle`, coherente con `java.version=17`.
2. Levantar la solución mediante `scripts/build-and-run.ps1`.
3. Comprobar la salud de Gateway, monolito y microservicios.
4. Ejecutar `scripts/demo-e2e.ps1` para crear usuarios, cuentas y una transferencia.
5. Ejecutar `scripts/collect-reto5-evidence.ps1` para repetir las tres pruebas de resiliencia.
6. Mostrar los saldos resultantes y la notificación creada.
7. Consultar el mismo `traceId` en el dashboard `FinBank - Reto 5 Evidence`.
8. Revisar en Prometheus que los targets están activos.
9. Mostrar el lag de los grupos Kafka y las tablas Outbox sin pendientes.
10. Presentar los contratos de `event-contracts/` y las consultas de `migration/`.
11. Cerrar con las limitaciones de producción, sin presentarlas como trabajo terminado.

# 17. Conclusión

El resultado más importante del reto no es haber terminado con más contenedores. Es haber separado dos responsabilidades sin perder control sobre el dinero ni ocultar las fallas parciales que aparecen en un sistema distribuido.

Notifications fue una primera extracción prudente: permitió aprender a enrutar, desplegar y migrar con una responsabilidad que tolera demoras. Transfers exigió un criterio más estricto. Lo convertimos en coordinador del proceso, pero mantuvimos en Accounts la única operación capaz de modificar ambos saldos. Esa frontera fue más valiosa que intentar alcanzar una arquitectura completamente distribuida en una sola iteración.

Las pruebas de idempotencia, Outbox y DLT mostraron que los patrones no están únicamente descritos. La traza y los logs permitieron reconstruir la misma transferencia a través de cuatro componentes. Al mismo tiempo, las limitaciones anotadas —el endpoint legado y la falta de persistencia de Kafka local— recuerdan que una demostración funcional todavía necesita endurecimiento antes de producción.

El siguiente paso razonable no sería extraer otro módulo de inmediato. Primero convendría cerrar esas deudas, automatizar las pruebas entre procesos y ensayar la migración con un volumen representativo. Sólo después, y con métricas reales, tendría sentido volver a discutir la frontera de Accounts, Auth o Audit.

# Apéndice A — Ejemplo de TransferCompleted.v1

```json
{
  "specversion": "1.0",
  "id": "6638cb58-8ba2-4d46-b3dc-ecdd01278737",
  "source": "/finbank/transfers-service",
  "type": "com.finbank.transfer.completed.v1",
  "subject": "transfer/51ed5147-ee9b-44d3-85c2-321eca9764d7",
  "time": "2026-08-02T15:30:00Z",
  "datacontenttype": "application/json",
  "dataschema": "schemas/transfer-completed-v1.json",
  "traceparent": "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
  "correlationid": "51ed5147-ee9b-44d3-85c2-321eca9764d7",
  "causationid": "335bcb2b-4fbd-46b0-b95f-50607bda83db",
  "data": {
    "transferId": "51ed5147-ee9b-44d3-85c2-321eca9764d7",
    "userId": "b9b891bb-924f-4f63-b154-a172bf73d02d",
    "sourceAccountId": "98934c41-d13c-44fe-82f2-4da7498a7118",
    "targetAccountId": "ffb250f9-bb37-42ed-acf5-6ce5f0e6b256",
    "amount": "250.0000",
    "status": "COMPLETED"
  }
}
```

# Apéndice B — Reglas de idempotencia

- `POST /transfers` vincula `Idempotency-Key` con el usuario y el hash de la solicitud.
- Una clave repetida con contenido diferente genera conflicto.
- `transferId` identifica el proceso en todos los componentes.
- Los registros Outbox utilizan un `event_id` único.
- Cada Inbox aplica unicidad sobre consumidor y evento.
- Accounts conserva el resultado por `transferId`.
- Notifications aplica unicidad sobre el evento que originó el aviso.

# Apéndice C — Criterio de finalización

La solución del reto se considera funcionalmente terminada cuando los dos microservicios poseen bases independientes, el Gateway conserva las rutas externas, Kafka conecta los componentes, los saldos cambian de forma atómica, los duplicados no repiten efectos y una misma traza puede seguirse de extremo a extremo.

Para producción se añaden condiciones más exigentes: persistencia y replicación de Kafka, desactivación de endpoints legados, gestión centralizada de secretos, TLS, pruebas automatizadas entre procesos, alertas operativas y ensayo formal de rollback.
