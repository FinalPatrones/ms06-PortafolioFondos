# Manual técnico — ms06: Portafolio y Fondos

## 1. Descripción general

**ms06** mantiene el libro financiero de **Acciones UD**: saldo disponible y reservado, posiciones, movimientos, reservas, comisiones y ganancias/pérdidas. Participa en la saga de trading de ms04 y contabiliza sus ejecuciones y compensaciones.

Gestiona depósitos mediante Stripe Checkout a través de ms11, retiros con OTP de ms01 y efectivo retirable validado con ms05. Administra porcentajes de comisión, reparto con comisionistas, registro de sus liquidaciones y el fondo de ingresos de Acciones UD.

La ejecución bursátil y las transferencias del custodio corresponden a ms05; el procesamiento de pagos corresponde a ms11. ms06 registra sus efectos contables de forma trazable e idempotente.

## 2. Tecnologías y arquitectura interna

| Tecnología | Uso |
|---|---|
| Java 17, Spring Boot 4.1.1 | Aplicación |
| Spring MVC, Jakarta Validation, RestClient | API, validación e integración HTTP |
| Spring JDBC, JdbcClient, HikariCP | Acceso explícito al libro y pools |
| PostgreSQL y Flyway | Transacciones, bloqueos, triggers y migraciones |
| Spring AMQP / RabbitMQ | Inbox y outbox en `/critico` |
| Spring Data Redis | Lectura de cotizaciones compartidas |
| BigDecimal | Montos y cantidades |
| Springdoc, Actuator | OpenAPI y salud |
| Maven, Checkstyle, PMD, JaCoCo | Construcción y calidad |
| JUnit y Testcontainers PostgreSQL | Pruebas unitarias y de integración |

El acceso persistente se implementa principalmente mediante JDBC, no mediante entidades JPA. Dependencias en [pom.xml](pom.xml).

| Ruta bajo el paquete `co.edu.udistrital.accionesud.portafolio` | Responsabilidad |
|---|---|
| [dominio](src/main/java/co/edu/udistrital/accionesud/portafolio/dominio) | Cuenta, posición, reserva, movimientos y valores |
| [libro](src/main/java/co/edu/udistrital/accionesud/portafolio/libro) | SQL transaccional y lecturas db02 |
| [servicio](src/main/java/co/edu/udistrital/accionesud/portafolio/servicio) | Fondos, reservas, liquidación, comisión y valorización |
| [eventos](src/main/java/co/edu/udistrital/accionesud/portafolio/eventos) | Consumo, generación y publicación |
| [cotizaciones](src/main/java/co/edu/udistrital/accionesud/portafolio/cotizaciones) | Precios Redis/ms03 |
| [otp](src/main/java/co/edu/udistrital/accionesud/portafolio/otp), [custodio](src/main/java/co/edu/udistrital/accionesud/portafolio/custodio), [pagos](src/main/java/co/edu/udistrital/accionesud/portafolio/pagos) | Puertos y clientes ms01, ms05 y ms11 |
| [fondo](src/main/java/co/edu/udistrital/accionesud/portafolio/fondo), [liquidaciones](src/main/java/co/edu/udistrital/accionesud/portafolio/liquidaciones) | Ingresos de plataforma y pagos a comisionistas |
| [web](src/main/java/co/edu/udistrital/accionesud/portafolio/web) | Controladores, identidad y errores |
| [src/main/resources/db/migration](src/main/resources/db/migration) | Esquema y protecciones contables |
| [src/test](src/test), [postman](postman), [config](config) | Pruebas y reglas de calidad |

La consistencia se mantiene con transacciones locales y bloqueos pesimistas sobre cuenta, posición y reserva. El libro de movimientos es append-only. Los adaptadores separan identidad, pagos y custodio; inbox y outbox conectan la transacción contable con eventos confiables.

```mermaid
flowchart LR
    A[API y servicios ms06] --> D[(db01: libro)]
    A --> R[(db02: lecturas)]
    A --> I[ms01: OTP]
    A --> P[ms11: Stripe]
    A --> C[ms05: custodio]
    A --> V[Redis y ms03: precios]
    Q[RabbitMQ /critico] --> L[Liquidación e inbox]
    L --> D
    D --> O[Outbox]
    O --> Q
```

## 3. Configuración e instalación

### Variables y dependencias

Requiere JDK 17, PostgreSQL con base `bd_portafolio`, RabbitMQ y los componentes implicados en el flujo utilizado. Redis/ms03 aportan valorización; la base de lecturas db02 es opcional.

| Variables | Predeterminado / uso |
|---|---|
| `JDBC_DATABASE_URL`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `jdbc:postgresql://localhost:5432/bd_portafolio`, usuario `ms06`, contraseña vacía |
| `MS06_POOL` | `8` conexiones primarias |
| `DB02_JDBC_DATABASE_URL`, `DB02_POSTGRES_USER`, `DB02_POSTGRES_PASSWORD` | URL vacía: lecturas desde db01 |
| `MS06_DB02_POOL` | `4` conexiones de lecturas |
| `REDIS_CACHE_URL` | `redis://localhost:6379/0`; timeout Redis de 2 s |
| `MS03_URL` | `http://ms03:8080` |
| `MS01_URL`, `MS01_TIMEOUT` | `http://ms01:8080`, `5s` |
| `MS05_URL`, `MS05_TIMEOUT` | `http://ms05:8000`, `5s` |
| `MS11_URL`, `MS11_TIMEOUT` | `http://ms11:3000`, `15s` |
| `RABBITMQ_HOST`, `RABBITMQ_PORT` | `localhost`, `5672` |
| `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | Usuario `ms06`, contraseña vacía; vhost fijo `/critico` |
| `MS06_EVENTOS_COLA`, `MS06_EVENTOS_CONSUMIR` | `ms06.eventos`, `true` |
| `MS06_OUTBOX_HABILITADO`, `MS06_OUTBOX_INTERVALO` | `true`, `500ms` |
| `MS06_FONDOS_LIMITE_DIARIO` | `50000`; monto diario por sentido; cero desactiva límite |
| `MS06_FONDOS_OPERACIONES_POR_DIA` | `1`; cero desactiva límite de cantidad |
| `MS06_FONDOS_ZONA` | `America/New_York` |

El puerto HTTP por defecto es 8080, modificable con `SERVER_PORT`; CD utiliza 8106 en el host. PostgreSQL y Redis usan los puertos de sus URL, y RabbitMQ 5672. La topología AMQP debe existir en infraestructura. Los secretos se inyectan mediante entorno seguro.

### Local y Docker

```powershell
# Desde la raíz; el secreto referenciado debe existir en la sesión
$env:JDBC_DATABASE_URL = 'jdbc:postgresql://localhost:5432/bd_portafolio'
$env:POSTGRES_USER = 'ms06'
$env:POSTGRES_PASSWORD = $env:MS06_LOCAL_DB_PASSWORD
.\mvnw.cmd spring-boot:run

# Empaquetar
.\mvnw.cmd -B package
java -jar target/ms06-portafolio-fondos-0.0.1-SNAPSHOT.jar
```

Flyway crea y actualiza el esquema al arrancar. Para operación aislada sin bus, se pueden desactivar consumo y publicador con `MS06_EVENTOS_CONSUMIR=false` y `MS06_OUTBOX_HABILITADO=false`; los flujos distribuidos requieren después publicación y dependencias habilitadas.

```powershell
docker build -t acciones-ud/ms06:local .
docker run -d --name ms06 -p 127.0.0.1:8106:8080 --env-file <archivo-env-seguro> acciones-ud/ms06:local
```

El [Dockerfile](Dockerfile) compila con Temurin 17 y ejecuta el JAR con JRE 17 y usuario de sistema. La compilación de imagen omite pruebas. Configurar URL accesibles desde el contenedor usando DNS de red Docker o `host.docker.internal` en Docker Desktop. El Compose se mantiene en inf04.

## 4. Funcionamiento y persistencia

### Reserva y liquidación

La validación informa recursos requeridos/disponibles sin reservar. La reserva es idempotente por `ordenId`: en compra mueve saldo disponible a reservado; en venta bloquea cantidad de la posición. Cuenta y posición se bloquean para impedir reservas concurrentes sobre los mismos recursos. Liberar devuelve únicamente el remanente y no modifica una reserva ya cerrada.

Las ejecuciones recibidas se registran con inbox en la misma transacción. Una compra consume reserva, registra coste y comisión y actualiza posición/costo promedio. Una venta reduce posición, acredita ingreso neto y registra ganancia o pérdida realizada contra el costo base. Las ejecuciones parciales consumen progresivamente la reserva; al terminar se libera el excedente. Rechazo o cancelación compensan lo que quede reservado.

Los cálculos monetarios usan BigDecimal. La parametrización inicial contempla comisión del 2 % y reparto 60/40 cuando hay comisionista; los parámetros por mercado y vigencia se consultan al liquidar. La porción de plataforma se incorpora al fondo de Acciones UD y la del comisionista se registra para liquidación.

**Consistencia con hechos externos:** la reserva y el retiro exigen recursos suficientes, pero una ejecución real superior al margen reservado o un reverso de dinero ya gastado puede dejar disponible negativo. El servicio registra el hecho y la advertencia en vez de omitir un movimiento ocurrido fuera de la plataforma.

### Depósitos, retiros y reversos

1. El inversionista activo solicita Checkout; ms06 valida límites y pide la sesión a ms11 sin acreditar saldo todavía.
2. Tras confirmar Stripe, ms11 invoca el endpoint interno de acreditación. La referencia `STRIPE:<depositoId>` evita créditos repetidos.
3. La acreditación guarda movimiento y `FondosDepositados`; ms05 refleja la transferencia en el custodio.
4. Para retirar, ms06 valida límites, saldo y efectivo retirable antes de pedir OTP y nuevamente al confirmar.
5. El OTP se vincula a operación e importe y lo verifica ms01. El retiro guarda débito y `FondosRetirados`; ms05 realiza la transferencia de salida.
6. `TransferenciaRechazada` o un reverso de ms11 añade un movimiento compensatorio. Si un depósito Stripe es rechazado por el custodio, se solicita además su devolución mediante ms11.

`retirable = min(max(disponible, 0), max(efectivoRetirableCustodio, 0))`. Si el adaptador no informa límite externo, se utiliza el disponible positivo. Ante fallo de ms05 en la validación de retiro, no se mueve saldo y se devuelve error de dependencia. Las retenciones ACH pueden permitir comprar y, a la vez, impedir retirar.

La ventana de límites agrupa sábado y domingo con el siguiente lunes según la zona configurada. El flujo público de depósito con código responde `410 DEPOSITO_POR_STRIPE`; el depósito operativo se inicia por Checkout.

### Portafolio, fondo y liquidaciones

La valorización lee `cot:{ticker}` en un MGET y pide a ms03 las cotizaciones faltantes. Si ambos fallan, se muestran posiciones sin valorizar. La PyG combina realizada con valoración de posiciones según los datos disponibles.

El fondo de plataforma mantiene cuenta y movimientos encadenados. Las liquidaciones administrativas agrupan comisiones pendientes por comisionista, cliente y orden. Registrar pago puede comprobar `totalEsperado`; una diferencia devuelve conflicto. La asignación de comisión a liquidación es definitiva, y el registro de liquidación es inmutable.

| Tabla/grupo | Contenido |
|---|---|
| `cuenta_saldo`, `posicion` | Disponible/reservado y cantidad/costo promedio |
| `reserva` | Recursos de cada orden y remanente |
| `movimiento` | Libro append-only, referencias de idempotencia y trazabilidad |
| `parametro_comision`, `parametro_division` | Configuración por vigencia |
| `comision`, `pyg_realizada` | Desglose cobrado y resultado de venta |
| `fondo_cuenta`, `fondo_movimiento` | Ingresos y libro de plataforma |
| `liquidacion_comisionista` | Pagos registrados y comisiones asignadas |
| `inbox`, `outbox` | Recepción idempotente y publicación |

Los triggers protegen movimientos, fondo, liquidaciones y asignación de comisiones. Las lecturas pesadas de portafolio, PyG y lista de movimientos usan db02 si está configurada; saldo, reservas, validación y detalle de movimiento usan db01. Sin URL db02 se usa el primario; si db02 está configurada y cae, no hay conmutación automática por consulta.

## 5. Comunicación e integraciones

### Endpoints

Rutas directas; inf01 antepone `/api`. Los esquemas están en `/docs/openapi.json`, Swagger UI `/docs/` y [contratos.md](contratos.md).

| Método | Ruta | Función |
|---|---|---|
| GET | `/portafolio`, `/portafolio/posiciones/{ticker}`, `/pyg` | Posiciones y resultados propios |
| GET | `/fondos/saldo` | Cuenta propia |
| GET | `/fondos/movimientos`, `/fondos/movimientos/{id}` | Libro y desglose |
| POST | `/fondos/depositos/checkout` | Iniciar pago |
| GET | `/fondos/depositos/{id}` | Estado de pago y acreditación |
| POST | `/fondos/depositos` | Respuesta 410 orientada a Checkout |
| POST | `/fondos/otp`, `/fondos/retiros` | Desafío y confirmación de retiro |
| GET | `/fondos/retiros/disponible` | Disponible, retirable, retención y liberación |
| GET, PUT | `/admin/comisiones/parametros` | Configuración administrativa |
| GET | `/admin/comisiones/liquidaciones/pendientes` | Comisiones por pagar |
| POST, GET | `/admin/comisiones/liquidaciones` | Registrar pago o consultar historial |
| GET | `/admin/comisiones/liquidaciones/{id}` | Detalle de liquidación |
| GET | `/admin/comisiones/fondo` | Saldo y resumen de plataforma |
| GET | `/admin/comisiones/fondo/movimientos`, `/admin/comisiones/fondo/movimientos.csv` | Libro del fondo y exportación |
| POST | `/interno/fondos/validar`, `/interno/comisiones/calcular` | Servicios de previsualización para ms04 |
| POST, DELETE | `/interno/reservas`, `/interno/reservas/{id}` | Reserva y liberación |
| GET | `/interno/comisiones/ordenes?ids=...` | Comisión agregada por orden para ms12 |
| POST | `/interno/fondos/depositos`, `/interno/fondos/reversos` | Confirmación de pagos y reversos de ms11 |
| GET | `/actuator/health` | Salud |

### Eventos y clientes

| Dirección | Tipos |
|---|---|
| Consume | `OrdenEjecutada`, `OrdenEjecucionParcial`, `OrdenRechazada`, `OrdenCancelada`, `TransferenciaRechazada` |
| Publica | `SaldoActualizado`, `PortafolioActualizado`, `ComisionLiquidada`, `FondosDepositados`, `FondosRetirados` |

Los sobres v1 contienen `eventId`, tipo, productor e instante; se publican mediante outbox en `acciones.eventos` de `/critico`. Los eventos de ejecución proceden de ms05 y los de cancelación de ms04. El consumidor usa `ms06.eventos`.

Los clientes HTTP de [otp](src/main/java/co/edu/udistrital/accionesud/portafolio/otp), [custodio](src/main/java/co/edu/udistrital/accionesud/portafolio/custodio) y [pagos](src/main/java/co/edu/udistrital/accionesud/portafolio/pagos) integran respectivamente ms01, ms05 y ms11. Los precios vienen de Redis/ms03; no se contacta directamente a Stripe o Alpaca desde ms06.

## 6. Seguridad y tolerancia a fallos

La identidad pública proviene de cabeceras `X-Usuario-Id`, `X-Usuario-Roles` y `X-Usuario-Estado`, establecidas por inf01 tras validar JWT con ms01. El componente no incorpora validación JWT propia. Mover fondos exige inversionista activo; las rutas de parámetros y liquidaciones exigen administrador, y el fondo admite los roles administrativos/directivos establecidos en sus controladores. Las operaciones propias filtran por usuario.

Los endpoints internos confían en aislamiento backend; no añaden autenticación de servicio en sus controladores. Restringir el acceso directo y permitir que únicamente el gateway establezca identidad. Los retiros verifican OTP contextual; los depósitos confían en la confirmación de pago recibida de ms11.

Los bloqueos PostgreSQL serializan recursos y los identificadores únicos/inbox evitan repetir movimientos. Las correcciones se expresan como reversos, sin modificar registros originales. Outbox se confirma antes de marcar publicación y ofrece entrega al menos una vez; los receptores deben deduplicar.

El consumo configura prefetch diez y dos reintentos crecientes desde un segundo. Mensajes inválidos se rechazan sin reencolado normal; infraestructura gestiona DLQ. RabbitMQ y Redis están excluidos del indicador de salud, por lo que un estado UP no confirma esas integraciones.

Los errores usan RFC 9457 con `codigo` de negocio y `errores` para validación: 400 entrada, 401 identidad, 403 permiso, 404 recurso, 409 fondos/límites/conflictos, 410 depósito por Checkout, 422 regla inválida y 503 dependencia. Los errores OTP preservan la información de espera cuando corresponda.

## 7. Pruebas, operación y mantenimiento

```powershell
.\mvnw.cmd -B test
.\mvnw.cmd -B compile checkstyle:check pmd:check
.\mvnw.cmd -B verify
```

[Makefile](Makefile) agrupa calidad y colección Postman. `verify` incluye compilación estricta, linters, pruebas y umbral JaCoCo de 80 %; reporte en `target/site/jacoco/index.html`. Las integraciones usan PostgreSQL de Testcontainers y requieren Docker. Se prueban concurrencia de reservas, reversos, pagos, retiros, precios, fondo, liquidaciones y lecturas db02.

La colección de [postman](postman) requiere el entorno indicado por su configuración y ms01/ms08 para OTP. El CI ejecuta calidad y CD recrea el servicio, comprobando `/actuator/health` en 8106 del host.

```powershell
curl.exe -f http://localhost:8106/actuator/health
docker logs --tail 100 ms06
```

| Síntoma | Revisión |
|---|---|
| Checkout falla | Disponibilidad ms11, límites y respuesta de pagos |
| Retiro rechazado por liquidación | Consultar efectivo retirable y fecha de liberación del custodio |
| OTP inválido | Usuario, operación e importe deben coincidir con el desafío |
| Valoración vacía | Revisar Redis, ms03 y tickers de posiciones |
| Saldo negativo | Analizar ejecución sobre margen o reverso; preservar evidencia y compensaciones |
| Movimiento reciente no aparece en lista | Verificar retraso db02 y detalle en primario |
| Liquidación rechaza total | Recargar comisiones pendientes y cotejar `totalEsperado` |
| Evento no se refleja | Revisar consumidor, inbox, outbox, bindings y DLQ |

Respaldar libro, posiciones, reservas, comisiones, liquidaciones e identidades de eventos conjuntamente. No corregir saldo eliminando movimientos. Supervisar saldos negativos, reservas abiertas, transferencias rechazadas, coherencia del fondo y comisiones sin liquidar. Probar restauración y continuidad de eventos con ms04, ms05 y ms11; mantener las protecciones append-only al evolucionar el esquema.

Manual elaborado por lectura del código, migraciones, pruebas y configuración; no se ejecutaron instalaciones ni pruebas.
