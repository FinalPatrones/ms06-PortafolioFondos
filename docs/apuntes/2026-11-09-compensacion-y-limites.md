# Compensación de fondos y límites del custodio — 9 nov 2026

## Hallazgo

ms06 acreditaba el saldo antes de saber si Alpaca aceptaba la transferencia, y nadie lo deshacía cuando la rechazaba. En producción, 3 de 5 depósitos (USD 1.020.000) quedaron acreditados sin dinero en el broker. El detalle está en el apunte de ms05 del mismo día.

## Cambio

- **Compensación:**
  - `TransferenciaRechazada` (E33, de ms05) registra el movimiento inverso, `REVERSO_DEPOSITO` o `REVERSO_RETIRO` (tipos nuevos, migración `V2`), con referencia `REVERSO:<movimientoId>`. Se aplica una sola vez, aunque llegue otro evento del mismo movimiento.
  - Se publica `SaldoActualizado`.
  - El libro sigue siendo de solo agregar: el depósito original no se toca.
  - El saldo puede quedar negativo si el usuario ya usó el dinero. Se registra igual, porque el dinero nunca llegó al broker, y queda en el log.
- **Límites del custodio** (`LimitesFondos`, `ms06.fondos.*`):
  - USD 50.000 por día hábil y sentido (`LIMITE_DIARIO`).
  - Una operación por día hábil y sentido (`LIMITE_OPERACIONES`).
  - Ambos responden 409 y se validan **al pedir el código** (no se envía en vano) y otra vez al confirmar.
  - El día se cuenta en `America/New_York`; sábado y domingo cuentan como el lunes.
  - Con 0 no hay límite.
  - Los depósitos ya revertidos siguen contando en el cupo del día, lo que es más estricto que Alpaca. Se aceptó así por simplicidad.

## Verificación

`./mvnw verify`: `javac -Werror`, Checkstyle y PMD; 73 pruebas con PostgreSQL 17 real; cobertura de líneas del 97,1 %.

Pruebas nuevas:
- `CompensacionFondosTest`: reverso único, retiro devuelto, saldo negativo, eventos inválidos, límites por operación y por monto, y el código que no se envía.
- `LimitesFondosTest`: el caso real del domingo 8 nov a las 22:35 en Nueva York cuenta como lunes.
