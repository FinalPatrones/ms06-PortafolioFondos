# 25-nov · Retiros por transferencia, solo de lo liquidado

Rama `feat/ms06/fondos/retiros-por-transferencia`. Va con ms05 (`feat/ms05/fondos/estado-transferencias`) y el frontend (`feat/frontend/fondos/retiros-por-transferencia`). Se despliega después de ms05. Reemplaza la parte de retiros de `2026-11-25-depositos-stripe.md`.

## Por qué

En producción, un usuario depositó por Stripe y retiró minutos después. ms06 aceptó el retiro, devolvió una parte a la tarjeta y publicó `FondosRetirados`; Alpaca rechazó la transferencia de salida porque la de entrada aún no se liquidaba, y el `REVERSO_RETIRO` devolvió el saldo. Resultado: aviso "Retiro rechazado" y el dinero dos veces (tarjeta y saldo).

## Qué cambió

- **El retiro sale completo por el custodio**, a la cuenta bancaria del usuario (simulada en el sandbox). ms06 ya no llama a `/interno/pagos/reembolsos` de ms11; el depósito por Stripe sigue igual.
- **Solo se retira lo liquidado.** ms05 ya sigue cada transferencia en Alpaca hasta `COMPLETADA`. ms06 le pregunta (`GET /interno/transferencias?movimiento_id=…`, solo lectura, sin token) por los depósitos de los últimos 10 días:
  - en liquidación = los que no están `COMPLETADA` ni `RECHAZADA` (los que ms05 aún no registró también cuentan);
  - `retirable = disponible − enLiquidacion` (lo en liquidación no pasa del disponible).
- Se valida al pedir el código (no se envía en vano) y al confirmar: 409 `FONDOS_EN_LIQUIDACION` con el monto retirable; 503 `CUSTODIO_NO_DISPONIBLE` si ms05 no responde.
- `GET /fondos/retiros/disponible` → `{disponible, retirable, enLiquidacion}` para la pantalla.
- `GET /fondos/movimientos/{id}` trae `transferencia` en depósitos y retiros (PENDIENTE, ENVIADA, COMPLETADA, RECHAZADA; null si no aplica, si es anterior a ms05 o si ms05 no responde).
- Se quitan `GET /fondos/retiros/reembolsable`, `aTarjeta`/`porTransferencia` y `REEMBOLSO_RECHAZADO`.

## Pruebas

- `RetirosTransferenciaTest` (PostgreSQL real, ms05 como doble): retiro sin Stripe, depósito en liquidación (409 al pedir el código y al confirmar), sin registro en ms05, rechazado, tope por el disponible, depósitos viejos sin consulta, ms05 caído y estado en el detalle.
- `Ms05TransferenciasTest` (`MockRestServiceServer`): una consulta con varios `movimiento_id` y errores.
- `mvn verify`: 105 pruebas, 0 violaciones de Checkstyle y PMD, cobertura del 95 % de líneas.
