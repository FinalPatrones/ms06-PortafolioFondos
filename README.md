# ms06 — Portafolio y Fondos

Microservicio de **Acciones UD**, plataforma web de day trading del proyecto final de *Diseño Arquitectural de Software y Patrones* (Universidad Distrital).

| Campo | Valor |
|---|---|
| ID | ms06 |
| Dominio | Trading |
| Lenguaje / framework | Java · Spring Boot |
| Almacenamiento | db01 PostgreSQL (`bd_portafolio`) · db02 réplica · db04 redis-cache (lectura) |
| Contratos | [contratos.md](contratos.md) (borrador) |
| Estado | Libro contable, saga y fondo de Acciones UD en producción. Depósitos con tarjeta por Stripe (ms11) y retiros por transferencia de lo ya liquidado en Alpaca (25-nov) |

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

## Depósitos con Stripe y retiros por transferencia (25-nov)

- **Depósito:** `POST /fondos/depositos/checkout` valida al inversionista ACTIVO y los límites del custodio y pide a ms11 la sesión de Stripe Checkout. No hay código: Stripe verifica al titular de la tarjeta. Cuando Stripe confirma el pago, ms11 llama a `POST /interno/fondos/depositos` y ms06 acredita (referencia `STRIPE:<depositoId>`, idempotente) y publica `FondosDepositados` como antes, así que ms05 sigue haciendo la transferencia en Alpaca.
- **Retiro:** sigue con el código y sale completo por transferencia del custodio (`FondosRetirados` → ms05 → Alpaca → banco del usuario). Nada vuelve a la tarjeta.
- **Solo se retira lo que Alpaca libera:** Alpaca retiene los depósitos ACH unos días (`hold_until`) aunque estén `COMPLETE`; en ese tiempo sirven para comprar, pero un retiro responde 403. Antes de enviar el código y otra vez al confirmar, ms06 pregunta a ms05 (`GET /interno/cuentas/{id}/retirable`) por el `cash_withdrawable` real: `retirable = min(disponible, cash_withdrawable)` y `liberaEn` = fin de la retención más próxima. Si se pide más, 409 `FONDOS_EN_LIQUIDACION`; si ms05 no responde, 503 `CUSTODIO_NO_DISPONIBLE` y no se mueve nada. Ese dinero sí sirve para comprar de inmediato. `GET /fondos/retiros/disponible` lo muestra y el detalle de un depósito o retiro trae `transferencia` (PENDIENTE, ENVIADA, COMPLETADA o RECHAZADA).
- **Reversos de Stripe:** contracargos, reembolsos hechos desde el Dashboard y reembolsos fallidos llegan por `POST /interno/fondos/reversos` y reutilizan `LiquidacionServicio.revertir`. Si el custodio rechaza la transferencia de un depósito por Stripe, además del reverso se pide a ms11 devolver el pago.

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
| `MS05_URL` | `http://ms05:8000` | Estado de las transferencias en Alpaca (`/interno/transferencias`, red backend, sin token). |
| `MS05_TIMEOUT` | `5s` | Conexión y lectura hacia ms05. |
| `MS11_URL` | `http://ms11:3000` | Pagos con Stripe (`/interno/pagos`, red backend). |
| `MS11_TIMEOUT` | `15s` | Conexión y lectura hacia ms11 (incluye la llamada a Stripe). |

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

## Licencia

Software propietario. © 2026 Daniel Mateo Ballesteros Molina, Carlos Alberto Barriga Gamez, Laura Culma y Alejandro Nuñez. Todos los derechos reservados.

No se permite usar, copiar, modificar, distribuir ni desplegar este código sin autorización escrita de los titulares. El docente y los evaluadores de la Universidad Distrital pueden consultarlo y ejecutarlo para revisarlo y calificarlo. Las dependencias de terceros conservan sus propias licencias. Las condiciones completas están en [`LICENSE`](LICENSE).
