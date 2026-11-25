# 25-nov · Depósitos y retiros con Stripe

Rama `feat/ms06/fondos/depositos-stripe`. Va con ms11 (`feat/ms11/pagos/depositos-reembolsos-stripe`) y el frontend (`feat/frontend/fondos/depositos-stripe`). Se despliega después de ms11.

## Qué cambió

- **Depósito:** `POST /fondos/depositos/checkout` valida que sea un inversionista ACTIVO y los límites del custodio, y pide a ms11 la sesión de Stripe Checkout.
  - El saldo **no** se toca ahí: se acredita cuando ms11 avisa que Stripe confirmó el pago (`POST /interno/fondos/depositos`, referencia `STRIPE:<depositoId>`).
  - Se publica `FondosDepositados` como antes, así que ms05 no cambia.
  - El depósito con código (`POST /fondos/depositos`) y el código para `DEPOSITO` responden 410 `DEPOSITO_POR_STRIPE`.
- **Doble sesión el mismo día:** la acreditación vuelve a validar los límites. Si el usuario pagó dos sesiones el mismo día, la segunda recibe 409 `LIMITE_OPERACIONES` y ms11 devuelve ese pago a la tarjeta.
- **Retiro:** sigue con el código. Dentro de la transacción, con la cuenta bloqueada, se llama a ms11 `POST /interno/pagos/reembolsos` con el id del movimiento que se va a insertar.
  - La respuesta trae `aTarjeta` (devuelto por Stripe) y `porTransferencia` (el resto, por el custodio).
  - Si Stripe rechaza el reembolso (409) o ms11 no responde (503), la transacción se deshace y no se descuenta nada.
  - `FondosRetirados` sale por el monto completo: el dinero sale de la cuenta de Alpaca en cualquier caso.
- **Reversos:** `POST /interno/fondos/reversos` reutiliza `LiquidacionServicio.revertir`, que se sacó de `revertirFondos` y ahora acepta montos parciales. Lo usan los contracargos, los reembolsos hechos desde el Dashboard (depósito) y los reembolsos a la tarjeta fallidos (retiro). Es idempotente por `referencia`.
- **Depósito por Stripe rechazado por el custodio:** cuando llega `TransferenciaRechazada`, además del `REVERSO_DEPOSITO` se pide a ms11 devolver el pago. Si ms11 no responde, el reverso queda igual y el error queda en el log, para devolverlo a mano.

## Pruebas

- `DepositosStripeTest` (PostgreSQL real, ms11 como doble), 13 casos: checkout, límites, 403, 503, 410, acreditación idempotente, estado, retiro con desglose y rollback, reembolsable, contracargo, reembolso fallido, reversos inválidos y devolución tras el rechazo del custodio.
- `Ms11PagosTest` (`MockRestServiceServer`): rutas, cuerpos y traducción de errores.
- Las pruebas que depositaban con código ahora acreditan por `/interno/fondos/depositos`.
- `mvn verify`: 98 pruebas, 0 violaciones de Checkstyle y PMD, y cobertura del 96,8 % de líneas.
