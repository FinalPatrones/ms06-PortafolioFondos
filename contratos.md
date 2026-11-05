# Contratos — ms06 Portafolio y Fondos

> **Estado: borrador.** Solo se enuncian los endpoints y eventos que debe tener el servicio. Los esquemas de petición y respuesta, los códigos de error y el versionado se definirán durante el desarrollo. **Implementado (4 nov):** `POST /fondos/otp` y el cliente del código de ms01 (sección "Depósitos y retiros con código").

**Convenciones de rutas**

- Las rutas públicas se exponen como `/api/<ruta>` a través de inf01 (Nginx) y requieren el JWT emitido por ms01.
- `/interno/*` solo existe en la red `backend`; nunca se publica en inf01.

## Endpoints REST

| Método | Ruta | Acceso | Descripción |
|---|---|---|---|
| GET | `/portafolio` | JWT | Posiciones con valorización y porcentaje de ganancia o pérdida. |
| GET | `/portafolio/posiciones/{ticker}` | JWT | Detalle de una posición. |
| GET | `/fondos/saldo` | JWT | Saldo disponible, reservado y total. |
| POST | `/fondos/otp` | JWT · inversionista ACTIVO | Pide a ms01 el código de un depósito o un retiro por un monto. **Implementado.** |
| POST | `/fondos/depositos` | JWT · inversionista ACTIVO | Depósito con código e `Idempotency-Key` (AUD-144). |
| POST | `/fondos/retiros` | JWT · inversionista ACTIVO | Retiro con código e `Idempotency-Key`; no supera el disponible (AUD-144). |
| GET | `/fondos/movimientos` | JWT | Libro de movimientos con filtros. |
| GET | `/fondos/movimientos/{id}` | JWT | Desglose: valor, comisión de Acciones UD y comisión del comisionista. |
| GET | `/pyg?desde=&hasta=` | JWT | Ganancias y pérdidas en el periodo. |
| GET | `/comisionistas/me/liquidaciones` | JWT · comisionista | Liquidación del comisionista autenticado. |
| GET, PUT | `/admin/comisiones/parametros` | JWT · administrador | Porcentaje por mercado y división Acciones UD / comisionista. |
| POST | `/interno/fondos/validar` | Interno (ms04) | Valida fondos (compra) o acciones (venta). |
| POST | `/interno/comisiones/calcular` | Interno (ms04) | Calcula la comisión de una orden. |
| POST, DELETE | `/interno/reservas` | Interno (ms04) | Crea o libera una reserva de saldo (saga). |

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

## Llamadas síncronas a otros servicios

| Destino | Interfaz | Motivo |
|---|---|---|
| ms01 | `POST /interno/usuarios/{id}/otp` y `…/otp/verificar` | Código de un solo uso de depósitos y retiros (`MS01_URL`, por defecto `http://ms01:8080`). |
| ms05 | `/interno/transferencias` (AUD-194) | Fondeo en el sandbox de Alpaca (pendiente). |

## Eventos publicados (RabbitMQ, con outbox)

| Evento | Canal | Consumidores |
|---|---|---|
| `SaldoActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `PortafolioActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `ComisionLiquidada` | `/critico` → `/soporte` | ms09, ms10 |

## Eventos consumidos (con inbox por `event_id`)

| Evento | Publicador | Efecto en ms06 |
|---|---|---|
| `OrdenEjecutada` / `OrdenEjecucionParcial` | ms05 | Liquida: posición, movimiento y comisión. |
| `OrdenRechazada` | ms05 | Libera la reserva (compensación). |
| `OrdenCancelada` | ms04 | Libera la reserva. |

## Datos leídos de otros servicios

| Recurso | Almacén | Uso |
|---|---|---|
| `cot:{ticker}` | db04 (de ms03) | Valorizar posiciones. |
