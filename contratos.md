# Contratos — ms06 Portafolio y Fondos

> **Estado (5-nov):** implementados los endpoints de fondos, portafolio, PyG, parámetros de comisión y los internos de la saga. Esquemas completos en `/docs/openapi.json` (por la IP: `/ms06/docs/`). Errores RFC 9457 con `codigo` (`FONDOS_INSUFICIENTES`, `ACCIONES_INSUFICIENTES`, `NO_ENCONTRADO`, `DATOS_INVALIDOS`, `SIN_PERMISO`). **28-nov:** `/comisionistas/me/liquidaciones` (el comisionista ve lo suyo) y el evento `ComisionistaLiquidado`. **Implementado (4 nov):** `POST /fondos/otp` y el cliente del código de ms01 (sección "Depósitos y retiros con código").

**Convenciones de rutas**

- Las rutas públicas se exponen como `/api/<ruta>` a través de inf01 (Nginx) y requieren el JWT emitido por ms01.
- `/interno/*` solo existe en la red `backend`; nunca se publica en inf01.

## Endpoints REST

| Método | Ruta | Acceso | Descripción |
|---|---|---|---|
| GET | `/portafolio` | JWT | Posiciones con valorización y porcentaje de ganancia o pérdida. |
| GET | `/portafolio/posiciones/{ticker}` | JWT | Detalle de una posición. |
| GET | `/fondos/saldo` | JWT | Saldo disponible, reservado y total. |
| POST | `/fondos/otp` | JWT · inversionista ACTIVO | Pide a ms01 el código de un **retiro** por un monto. Para `DEPOSITO` responde 410 `DEPOSITO_POR_STRIPE` (25-nov). |
| POST | `/fondos/depositos/checkout` | JWT · inversionista ACTIVO | **25-nov:** valida la cuenta y los límites del custodio y abre Stripe Checkout (ms11): `{depositoId, url}`. 409 `LIMITE_*`, 503 `PAGOS_NO_DISPONIBLES`. El saldo se acredita cuando Stripe confirma el pago. |
| GET | `/fondos/depositos/{id}` | JWT | **25-nov:** estado del depósito en Stripe (`pendiente`, `pagado`, `fallido`, `vencido`, `rechazado`), `motivoFallo` y `acreditado`. |
| POST | `/fondos/depositos` | JWT | **25-nov:** 410 `DEPOSITO_POR_STRIPE` (antes: depósito con código). |
| POST | `/fondos/retiros` | JWT · inversionista ACTIVO | Retiro con código e `Idempotency-Key`; sale completo por transferencia del custodio. **25-nov:** solo de lo ya liquidado en Alpaca: 409 `FONDOS_EN_LIQUIDACION` si se pide más; 503 `CUSTODIO_NO_DISPONIBLE` si ms05 no responde (no se descuenta nada). `POST /fondos/otp` valida lo mismo antes de enviar el código. |
| GET | `/fondos/retiros/disponible` | JWT | **25-nov:** `{disponible, retirable, enLiquidacion, liberaEn}`: `retirable` no pasa del efectivo que Alpaca deja retirar (retiene los depósitos unos días); `liberaEn`, cuándo termina la retención más próxima. 503 si ms05 no responde. |
| GET | `/fondos/movimientos` | JWT | Libro de movimientos con filtros `tipo`, `ticker` (19-nov, desglose de compras de una posición), `desde`, `hasta`, `pagina` y `tamano`. |
| GET | `/fondos/movimientos/{id}` | JWT | Desglose: valor, comisión de Acciones UD y comisión del comisionista. |
| GET | `/pyg?desde=&hasta=` | JWT | Ganancias y pérdidas en el periodo. |
| GET | `/comisionistas/me/liquidaciones/pendiente?hasta=` | JWT · comisionista | **28-nov (HU-66):** lo que se le debe al comisionista y no se ha pagado hasta `hasta` (UTC, incluido; por defecto hoy): `{ hasta, total, comisiones, primeraComision, ultimaComision, clientes: [...] }` (clientes y órdenes como en el cierre del administrador). Sin comisiones: total 0, fechas `null`. 403 si no es `COMISIONISTA`. |
| GET | `/comisionistas/me/liquidaciones?pagina=&tamano=` · `/comisionistas/me/liquidaciones/{id}` | JWT · comisionista | **28-nov:** sus liquidaciones (la más reciente primero; `tamano` ≤ 100) `{ contenido: [{ id, periodoDesde, periodoHasta, total, comisiones, fechaPago, referencia, notas, liquidadaEn }], pagina, tamano, total }` y el detalle `{ liquidacion, clientes }`. Sin `registradaPor`. 404 si no existe **o es de otro comisionista**. inf01 ya enruta este prefijo a ms06 (el resto de `/api/comisionistas` va a ms12). |
| GET, PUT | `/admin/comisiones/parametros` | JWT · administrador | Porcentaje por mercado y división Acciones UD / comisionista. |
| GET | `/admin/comisiones/liquidaciones/pendientes?hasta=` | JWT · administrador | **27-nov (HU-66 · RF-54 · CU-31):** cierre del periodo. Lo que se debe a cada comisionista hasta el día `hasta` (UTC, incluido; por defecto hoy): `{ hasta, total, comisiones, comisionistas: [{ comisionistaId, total, comisiones, primeraComision, ultimaComision, clientes: [{ clienteId, total, comisiones, ordenes: [{ ordenId, ticker, tipoMovimiento, ultimaEjecucion, ejecuciones, base, porcentaje, comision, parteComisionista }] }] }] }`. Solo cuenta la parte del comisionista. |
| POST | `/admin/comisiones/liquidaciones` | JWT · administrador | **27-nov:** registra el pago `{ comisionistaId, hasta, fechaPago, referencia (3–100), notas? (≤ 500), totalEsperado? }` de todas sus comisiones pendientes hasta `hasta`. 201 `{ liquidacion, clientes }`. Definitivo (trigger: `comision.liquidacion_id` solo pasa de nulo a un valor; la liquidación es append-only). 409 `SIN_COMISIONES_PENDIENTES`, `TOTAL_DESACTUALIZADO` (si `totalEsperado` no coincide), `REFERENCIA_REPETIDA` (misma referencia para el mismo comisionista); 422 `DATOS_INVALIDOS`. |
| GET | `/admin/comisiones/liquidaciones?comisionista=&pagina=&tamano=` · `/admin/comisiones/liquidaciones/{id}` | JWT · administrador | **27-nov:** historial (la más reciente primero; `tamano` ≤ 100) y detalle con las comisiones pagadas por cliente y por orden. 404 si no existe. |
| GET | `/admin/comisiones/fondo?desde=&hasta=` · `/fondo/movimientos?desde=&hasta=&comisionista=&pagina=&tamano=` · `/fondo/movimientos.csv` | JWT · administrador o junta directiva | **15-nov:** fondo de Acciones UD: saldo, totales del periodo, entradas por mes, `consistente` y libro append-only con saldo encadenado y origen de cada comisión. |
| POST | `/interno/fondos/validar` | Interno (ms04) | Valida fondos (compra) o acciones (venta). |
| POST | `/interno/comisiones/calcular` | Interno (ms04) | Calcula la comisión de una orden. |
| GET | `/interno/comisiones/ordenes?ids=` | Red backend (ms12) | **19-nov.** Comisión cobrada por orden (suma de sus ejecuciones): `[{ ordenId, base, porcentaje, total, parteAccionesUd, parteComisionista, parteLiquidada, liquidacionId }]`; las órdenes sin ejecutar no aparecen. **28-nov:** `parteLiquidada` es lo ya pagado al comisionista y `liquidacionId` la liquidación más reciente que pagó alguna ejecución (`null` si nada); ms12 deduce `LIQUIDADA`, `PARCIAL` o `POR_LIQUIDAR`. Hasta 200 ids. |
| POST | `/interno/reservas` | Interno (ms04) | Crea la reserva de fondos o acciones (idempotente por `ordenId`). |
| DELETE | `/interno/reservas/{reservaId}` | Interno (ms04) | Libera lo que quede de la reserva. |
| POST | `/interno/fondos/depositos` | Interno (ms11) | **25-nov:** acredita un depósito que Stripe confirmó, idempotente por `depositoId` (referencia `STRIPE:<depositoId>`): 201 nuevo, 200 si ya estaba. 409 `LIMITE_*` si el custodio no lo aceptaría (ms11 devuelve el pago). |
| POST | `/interno/fondos/reversos` | Interno (ms11) | **25-nov:** `REVERSO_DEPOSITO` (reembolso desde Stripe, contracargo) o `REVERSO_RETIRO`, parcial, idempotente por `referencia`. 404 si no hay original. |

## Depósitos y retiros con código (HU-33 · RF-35 · CU-22)

El usuario llega en `X-Usuario-Id`, `X-Usuario-Roles` y `X-Usuario-Estado`, que pone inf01 tras validar el JWT (nunca del cuerpo). Sin `X-Usuario-Id` válido: 401. Solo un `INVERSIONISTA` en estado `ACTIVO` mueve fondos: 403 en otro caso (HU-07 CA3). Errores en RFC 9457 (`application/problem+json`).

| Ruta | Cuerpo | Respuesta |
|---|---|---|
| `POST /fondos/otp` | `{ operacion: DEPOSITO\|RETIRO, monto (> 0, máx. 9 enteros y 2 decimales) }` | 202 `{ canal, destino (enmascarado), expiraEn: 300 }` · 400 con `errores` · 401 · 403 (también si ms01 no conoce al usuario) · 429 con `Retry-After` y `reintentarEn` (60 s entre envíos o envíos agotados) · 503 si ms01 o ms08 fallan. |
| `POST /fondos/depositos`, `POST /fondos/retiros` (AUD-144, pendiente) | `{ monto, codigoOtp }` + cabecera `Idempotency-Key` | Propuesta para AUD-144: mismo `monto` con el que se pidió el código. El código incorrecto da 401 con `intentosRestantes`; el vencido o ya usado, 401; los intentos agotados, 429; ms01 caído, 503 (no se mueve dinero). |

**Cómo se ata el código:** ms06 manda a ms01 la referencia `USD:<monto con 2 decimales>` (`150.5` → `USD:150.50`), al pedir y al validar. Si el monto cambia, el código no sirve. El código se consume al validarlo.

**Orden en depósito y retiro (para AUD-144):**

1. `FondosOtpControlador.exigirQuePuedaMoverFondos`.
2. La llave de idempotencia: un reintento de una operación ya hecha devuelve su resultado sin volver a validar el código, porque ya se consumió.
3. `SegundoFactor.verificar(usuario, operacion, monto, codigoOtp)`.
4. Las reglas de saldo, la transferencia en ms05 y el movimiento con `SaldoActualizado` por outbox.

Si ms05 falla después de validar el código, el usuario pide uno nuevo.

### Límites del custodio (9-nov)

Antes de enviar el código (`POST /fondos/otp`) y al confirmar, ms06 rechaza con 409 lo que Alpaca no aceptaría: `LIMITE_DIARIO` (más de USD 50.000 por día hábil y sentido) y `LIMITE_OPERACIONES` (más de una operación por día hábil y sentido). El día hábil se cuenta en `America/New_York`; sábado y domingo cuentan como el lunes. Variables: `MS06_FONDOS_LIMITE_DIARIO`, `MS06_FONDOS_OPERACIONES_POR_DIA` (0 = sin límite) y `MS06_FONDOS_ZONA`.

## Llamadas síncronas a otros servicios

| Destino | Interfaz | Motivo |
|---|---|---|
| ms01 | `POST /interno/usuarios/{id}/otp` y `…/otp/verificar` | Código de un solo uso de depósitos y retiros (`MS01_URL`, por defecto `http://ms01:8080`). |
| ms05 | `/interno/transferencias` (AUD-194) | Fondeo en el sandbox de Alpaca (pendiente). |
| ms05 | `GET /interno/cuentas/{id}/retirable`, `GET /interno/transferencias?movimiento_id=…` | **25-nov:** lo que Alpaca deja retirar y su fecha de liberación; estado de un depósito o retiro (detalle). Sin token (`MS05_URL`, por defecto `http://ms05:8000`). |
| ms11 | `/interno/pagos/depositos`, `/depositos/{id}`, `/depositos/{id}/devolucion` | **25-nov:** depósitos con Stripe Checkout (`MS11_URL`, por defecto `http://ms11:3000`). Los retiros ya no pasan por ms11. Si el custodio rechaza un depósito por Stripe (`TransferenciaRechazada`), además del reverso se pide a ms11 devolver el pago. |

## Eventos publicados (RabbitMQ, con outbox)

| Evento | Canal | Consumidores |
|---|---|---|
| `SaldoActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `PortafolioActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `ComisionLiquidada` | `/critico` → `/soporte` | ms09, ms10 |
| `FondosDepositados` / `FondosRetirados` | `/critico` → `/soporte` | ms05 (transferencia en Alpaca), ms09 |
| `ComisionistaLiquidado` (28-nov) | `/critico` → `/soporte` | ms08 (aviso al comisionista), ms09 |

Todos van al exchange `acciones.eventos` con la clave de enrutamiento igual al nombre del evento, `message_id` = `eventId`, `type` = tipo y `correlation_id` = `ordenId` cuando lo hay. El sobre es plano: `eventId`, `tipo`, `version` (1), `productor` (`ms06`) y `ocurridoEn` al mismo nivel que los datos. Montos y cantidades van como **texto decimal** (`toPlainString`), nunca como número.

### `SaldoActualizado` (versión 1)

Sale en la misma transacción de **todo** cambio de saldo: reserva de una compra, liberación (cancelación, rechazo o sobrante), liquidación de compra o venta, depósito y retiro.

```json
{
  "eventId": "5b0c7a7e-3f7e-4a43-9c0e-2d7a1c4f9a10", "tipo": "SaldoActualizado", "version": 1,
  "productor": "ms06", "ocurridoEn": "2026-11-09T15:00:02.418Z",
  "usuarioId": "8f14e45f-ceea-467f-a0e5-6f2b2c1d9e01",
  "disponible": "8450.25", "reservado": "1530.00", "moneda": "USD",
  "movimientoId": null, "tipoMovimiento": "RESERVA", "monto": "-1530.00",
  "ordenId": "c9a1d3e2-7b44-4f0a-8d61-3e5b2a9c7f11"
}
```

| Campo | Significado |
|---|---|
| `usuarioId` | Dueño de la cuenta (ms13 enruta por él). |
| `disponible`, `reservado` | Saldos **después** del cambio, con 2 decimales. Son la foto completa: el consumidor no necesita sumar. |
| `tipoMovimiento` | `RESERVA`, `LIBERACION`, `COMPRA`, `VENTA`, `DEPOSITO` o `RETIRO`. |
| `monto` | Cambio del disponible con signo (2 decimales): negativo al reservar, comprar o retirar. |
| `movimientoId` | Movimiento del libro; `null` en `RESERVA` y `LIBERACION`, que no son movimientos. |
| `ordenId` | Orden que lo causó; `null` en depósitos y retiros. |

### `PortafolioActualizado` (versión 1)

Sale al liquidar una ejecución (`OrdenEjecutada` u `OrdenEjecucionParcial`), con la posición resultante del ticker.

```json
{
  "eventId": "0e7d2c51-9b8a-4f3e-a1c2-77d9e4b6f023", "tipo": "PortafolioActualizado", "version": 1,
  "productor": "ms06", "ocurridoEn": "2026-11-09T15:00:05.102Z",
  "usuarioId": "8f14e45f-ceea-467f-a0e5-6f2b2c1d9e01",
  "ticker": "AAPL", "mercadoCodigo": "NASDAQ",
  "cantidad": "8", "costoPromedio": "189.4200",
  "ordenId": "c9a1d3e2-7b44-4f0a-8d61-3e5b2a9c7f11", "pygRealizada": null
}
```

| Campo | Significado |
|---|---|
| `cantidad` | Acciones que quedan **después** de la liquidación, sin ceros a la derecha (`"0"` si se vendió todo). |
| `costoPromedio` | Costo promedio de la posición, 4 decimales. |
| `pygRealizada` | Solo en ventas: ingreso neto menos costo base de lo vendido (2 decimales); `null` en compras. |

ms13 los reenvía al navegador como el mensaje `saldo`. La valorización a precio de mercado no viaja en el evento: la pantalla la pide a `GET /portafolio`.

### `ComisionistaLiquidado` (versión 1, 28-nov)

Sale en la misma transacción en que el administrador registra el pago (`POST /admin/comisiones/liquidaciones`). Agregado `LiquidacionComisionista`. No necesita bindings nuevos: el Shovel copia todo `/critico` a `/soporte`, donde ms08 y ms09 consumen `#`.

| Campo | Contenido |
|---|---|
| `liquidacionId` | Liquidación registrada. |
| `usuarioId`, `comisionistaId` | El comisionista al que se pagó (los dos con el mismo valor: ms08 y ms09 ubican al usuario por `usuarioId`). |
| `total`, `moneda` | Lo pagado (2 decimales, texto) y `USD`. |
| `comisiones` | Cuántas comisiones pagó. |
| `periodoDesde`, `periodoHasta`, `fechaPago` | Fechas `AAAA-MM-DD` (UTC). |
| `referencia` | Referencia del pago (transferencia, comprobante). Las notas no viajan. |

## Eventos consumidos (con inbox por `event_id`)

| Evento | Publicador | Efecto en ms06 |
|---|---|---|
| `OrdenEjecutada` / `OrdenEjecucionParcial` | ms05 | Liquida: posición, movimiento y comisión. |
| `OrdenRechazada` | ms05 | Libera la reserva (compensación). |
| `OrdenCancelada` | ms04 | Libera la reserva. |
| `TransferenciaRechazada` (E33) | ms05 | Compensación de fondos: movimiento `REVERSO_DEPOSITO` o `REVERSO_RETIRO` (referencia `REVERSO:<movimientoId>`, una sola vez) y `SaldoActualizado`. El saldo puede quedar negativo si ya se usó el dinero. |

## Datos leídos de otros servicios

| Recurso | Almacén | Uso |
|---|---|---|
| `cot:{ticker}` | db04 (de ms03) | Valorizar posiciones. |
