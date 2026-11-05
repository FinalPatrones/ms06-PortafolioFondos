# ms06 — Portafolio y Fondos

Microservicio de **Acciones UD**, plataforma web de day trading del proyecto final de *Diseño Arquitectural de Software y Patrones* (Universidad Distrital).

| Campo | Valor |
|---|---|
| ID | ms06 |
| Dominio | Trading |
| Lenguaje / framework | Java · Spring Boot |
| Almacenamiento | db01 PostgreSQL (`bd_portafolio`) · db02 réplica · db04 redis-cache (lectura) |
| Contratos | [contratos.md](contratos.md) (borrador) |
| Estado | Código de un solo uso de depósitos y retiros (`POST /fondos/otp` y cliente de ms01, 4 nov); el resto del libro contable está pendiente |

## Qué hace

Es el **libro contable del usuario**: posiciones, saldo disponible y reservado, movimientos, comisiones y ganancias o pérdidas. Incluye como módulo interno el cálculo de comisiones (antes era un servicio aparte).

- Posiciones por usuario: cantidad, precio promedio de compra y valor actual (con la cotización de db04).
- Saldo disponible, reservado y total.
- Reserva y liberación de saldo, invocadas de forma síncrona por la saga de ms04.
- Validación de fondos suficientes (compra) y de acciones suficientes (venta).
- Libro de movimientos **inmutable**: compra, venta, comisión, reserva y liberación.
- Comisión parametrizable por mercado (2 % por defecto) sobre precio × cantidad.
- División parametrizable cuando interviene un comisionista (60 % Acciones UD / 40 % comisionista), redondeo a 2 decimales.
- Liquidación de comisiones por comisionista.
- Ganancias y pérdidas realizadas y no realizadas por periodo.
- Conciliación del saldo interno con la cuenta del broker.

## Para qué lo hace

Es dinero: el saldo nunca puede quedar negativo, una orden no puede gastar el mismo saldo dos veces y cada peso debe poder explicarse. ms06 es el único que mueve saldo y lo hace con **consistencia fuerte local** y un libro de solo inserción, de modo que el saldo siempre se puede reconstruir sumando movimientos y sirve como evidencia ante auditoría. La comisión se calcula donde se liquida, sin coordinar otro servicio.

## Cómo lo hace

**Stack previsto**

- Spring Boot con Spring Data JPA y transacciones ACID.
- **Bloqueo pesimista** (`SELECT ... FOR UPDATE`) sobre la cuenta de saldo para impedir el doble gasto cuando llegan dos órdenes a la vez.
- `BigDecimal` para todos los montos.
- Spring AMQP para RabbitMQ (inf02, vhost `/critico`) y Spring Data Redis para leer `cot:{ticker}`.

**Papel en la saga:** ms04 llama de forma síncrona a `/interno/fondos/validar` y `/interno/reservas`. Cuando llega `OrdenEjecutada`, ms06 liquida (convierte la reserva en movimiento y comisión); cuando llega `OrdenRechazada` u `OrdenCancelada`, **libera la reserva** (compensación).

**Idempotencia:** inbox por `event_id`. Un `OrdenEjecutada` entregado dos veces por RabbitMQ no descuenta dos veces.

**Configuración externa:** el 2 % y la división 60/40 se guardan como parámetros y se cambian sin desplegar.

**Lecturas:** saldo y validaciones van siempre al primario (db01); el historial de movimientos puede leerse de la réplica (db02).

**Datos**

| Almacén | Contenido |
|---|---|
| db01 · `bd_portafolio` | posiciones, cuentas de saldo, movimientos, reservas, parámetros de comisión, inbox, outbox |
| db02 | lecturas de movimientos |
| db04 | lectura de `cot:{ticker}` para valorizar |

**Eventos**

- Publica: `SaldoActualizado`, `PortafolioActualizado`, `ComisionLiquidada`.
- Consume: `OrdenEjecutada`, `OrdenEjecucionParcial` y `OrdenRechazada` (ms05), `OrdenCancelada` (ms04).

**Principios de diseño**

| Principio | Qué facilita |
|---|---|
| Libro inmutable (append-only) | El saldo se reconstruye sumando movimientos; nada se borra. |
| Consistencia fuerte local | El saldo nunca queda negativo ni se reserva dos veces. |
| Idempotencia (inbox) | Los eventos duplicados no mueven dinero dos veces. |
| Configuración externa | Porcentajes y división cambian sin desplegar. |
| Alta cohesión | La comisión se calcula donde se liquida. |

## Pendientes

- La división 60/40 depende del escenario 6 (comisionistas), cuyo alcance sigue en negociación; el estado "Firmada por Comisionista" y la división aparecen en el enunciado de todos modos.
- Divisas: los requerimientos mencionan varias bolsas y monedas (RF-14, RF-46, RF-50), sujeto a PV-01.

## Calidad, pruebas e integración

```bash
make calidad       # javac -Werror + Checkstyle + PMD + pruebas + cobertura >= 80 % (lo mismo corre en calidad.yml)
make integracion   # Postman: ms06 en :8106, ms01 en :8101 y ms08 simulado en :3108 ya levantados
```

`postman/ms06-fondos.postman_collection.json` registra y activa un inversionista en ms01 (código leído del buzón de ms08 simulado) y recorre `POST /fondos/otp`: 401 sin cabeceras de inf01, 403 restringido o interno, 400, 202, 429 con `Retry-After`, y valida el código con la referencia que arma ms06. ms01 debe correr con `MS01_REENVIO_ESPERA=3s` (ver el README de ms01). Documentación OpenAPI en `/docs/openapi.json` y Swagger UI en `/docs/`.

| Variable | Por defecto | Uso |
|---|---|---|
| `MS01_URL` | `http://ms01:8080` | Endpoints internos de ms01 (red backend). |
| `MS01_TIMEOUT` | `5s` | Conexión y lectura hacia ms01. |

## Ejecución local

Spring Boot 4.1.1, Maven, Java 17 (web, validation, actuator, restclient, springdoc). Las demás librerías del stack previsto se agregan cuando se implementen.

```bash
./mvnw test              # pruebas
./mvnw spring-boot:run   # levanta el servicio en http://localhost:8080
```

Requiere JDK 17 o superior.

## Referencias

- Catálogo de arquitectura, sección 4.3 y DT-02, DT-03, DT-07.
- [contratos.md](contratos.md)
