# 2026-11-05 · Libro contable, reservas de la saga y portafolio (S4-01, 02, 03, 08, 10)

## Decisiones
- **Esquema** según `docs/EntidadRelación/ms06-PortafolioFondos` (Flyway `V1__portafolio.sql`).
  Diferencias: `reserva.pendiente` (lo que falta liquidar; baja con cada ejecución parcial) y
  `movimiento.referencia` única (`EJEC:<ejecucionId>`, `DEPOSITO:<usuario>:<Idempotency-Key>`)
  como segunda barrera de idempotencia junto al inbox. El libro es append-only (trigger).
- **Un movimiento por ejecución** (COMPRA o VENTA) con monto neto y su fila `comision`
  (base, %, total, partes); el desglose de `GET /fondos/movimientos/{id}` sale de ahí.
  RESERVA/LIBERACION no son movimientos: viven en `reserva` y en `cuenta_saldo.reservado`.
- **Comisión**: 2 % por defecto (`parametro_comision` con mercado `*`), por mercado con vigencia;
  con comisionista 60 % Acciones UD / 40 % comisionista (enunciado y notas del 7 oct). El contrato
  E18 decía "40/60": se corrigió en `contratos-eventos.md`. Redondeo HALF_UP a 2 decimales.
- **Compras a mercado**: ms04 reserva el total más un 5 % de margen; al ejecutarse se cobra el
  precio real y el sobrante vuelve al disponible. Si el precio real superara el margen, el broker
  ya ejecutó: se registra y se deja un log de sobregiro.
- **Depósitos y retiros**: OTP de ms01 atado a operación y monto; `Idempotency-Key` opcional.
  Se publican `FondosDepositados`/`FondosRetirados` para que ms05 cree la transferencia en Alpaca.
- **Portafolio**: precio de `cot:{ticker}` (db04, MGET) y, si falta, de ms03; sin precio la
  posición se muestra sin valorizar en vez de fallar. Costo promedio solo con precio (sin comisión).

## Verificación
`make calidad`: javac -Werror, Checkstyle, PMD, 48 pruebas sobre PostgreSQL real (Testcontainers),
cobertura de líneas 96,6 %. El `application.properties` de pruebas se movió a
`src/test/resources/config/` para que se sume al de `main` en lugar de reemplazarlo.

## Pendiente
- Conciliación del saldo con la cuenta de Alpaca; `liquidacion_comisionista` (escenario 6).
- Colección Postman de la saga completa (hoy cubre el OTP).

## Corrección pedida por SonarQube (PR #1)
`cuenta_saldo.moneda` pasa de `CHAR(3)` a `VARCHAR(3)` ("Use VARCHAR2 instead of CHAR"; en
PostgreSQL el equivalente es `VARCHAR`). Se cambió la V1 directamente porque ms06 aún no se ha
desplegado: ninguna base tiene aplicada la migración y Flyway no verá un checksum distinto.
`make calidad` sigue en verde (48 pruebas).

## Pruebas de apoyo (AUD-222, AUD-223)
- `ConcurrenciaReservasTest` (PostgreSQL real): 8 ventas de 3 acciones a la vez sobre 10 → pasan
  exactamente 3 y quedan 9 reservadas; 8 compras de USD 300 sobre USD 1 000 → pasan 3, disponible
  100 y reservado 900. Demuestra que el `FOR UPDATE` evita el doble gasto y la sobreventa.
- `ValorizacionTest`: costo promedio ponderado, venta sin cambiar el costo, PyG no realizada con
  precio al alza, a la baja y sin precio, redondeo HALF_UP de la comisión y cierre de la reserva.
`make calidad`: 55 pruebas.
