# Fondo de Acciones UD (15-nov)

La comisión que cobra la plataforma ya se dividía (100 % sin comisionista, 60/40 con él,
configurable en `/admin/comisiones/parametros`), pero no había una cuenta donde se viera lo que
entra a Acciones UD.

- **V3:** `fondo_cuenta` (una fila, saldo y número de movimientos) y `fondo_movimiento`
  (append-only con el mismo trigger del libro). Cada movimiento guarda su `secuencia`, el monto
  que entró (la parte de Acciones UD), el **saldo que dejó**, el desglose de la comisión y el
  origen (movimiento, orden, usuario, comisionista, ticker). La migración carga en orden las
  comisiones cobradas antes.
- La liquidación de compras y ventas acredita el fondo **en la misma transacción** que cobra la
  comisión, con la cuenta bloqueada (`FOR UPDATE`).
- `GET /admin/comisiones/fondo` (saldo, totales del periodo, por mes y `consistente`),
  `/movimientos` (filtro por fechas y comisionista) y `/movimientos.csv`. Roles ADMINISTRADOR y
  JUNTA_DIRECTIVA. Va bajo `/admin/comisiones` para usar la ruta de inf01 existente.
- Trazabilidad: `verificar()` recorre el libro (secuencia sin huecos, saldos encadenados, cuenta
  igual al último saldo) y el resumen lo muestra.

Verificación: `./mvnw verify` con `FondoIntegracionTest` sobre PostgreSQL real.
