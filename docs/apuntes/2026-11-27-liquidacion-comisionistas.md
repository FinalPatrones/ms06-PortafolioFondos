# Liquidación de comisionistas (27-nov)

HU-66 · RF-54 · CU-31 · pantalla UI-ADM-05 del FrontEnd (`/admin/liquidaciones`).

## Qué se decidió

- **Dónde vive:** en ms06, porque ya guarda cada comisión con su reparto congelado (`comision.parte_comisionista`, `comisionista_id`). V1 traía `liquidacion_comisionista` y `comision.liquidacion_id`, pero nada los usaba. No hubo que mover responsabilidades entre servicios.
- **Rutas:** bajo `/admin/comisiones/liquidaciones`, para reutilizar la `location /api/admin/comisiones` de inf01 (como el fondo). No hace falta tocar inf04.
- **Cierre de periodo = "todo lo pendiente hasta el día X"** (UTC, incluido), no un rango con inicio. Así ninguna comisión queda fuera por quedar entre dos periodos. `periodo_desde` se guarda como el día de la comisión más vieja que se pagó.
- **Concurrencia:** el registro bloquea las comisiones pendientes del comisionista (`FOR UPDATE OF c`). El frontend manda `totalEsperado` (lo que vio el administrador); si no coincide, responde 409 `TOTAL_DESACTUALIZADO` y no registra nada.
- **Definitivo:** con los triggers de V4, el desglose de una comisión no cambia, `liquidacion_id` solo pasa de nulo a un valor y la liquidación es append-only (`rechazar_cambios_libro`). La misma referencia no se repite para el mismo comisionista (`uq_liquidacion_referencia` → 409 `REFERENCIA_REPETIDA`).
- **Sin evento por ahora:** no se publica `ComisionistaLiquidado`. Ningún consumidor lo espera y, con `mandatory`, un evento sin binding en `/critico` bloquearía el outbox. Queda en el backlog (aviso al comisionista por ms08 y evidencia en ms09).

## Hallazgo

`movimiento.ocurrido_en` es la hora de ms06 al liquidar la ejecución (`reloj.instant()`), no `ocurridoEn` del evento de ms05. Las pruebas de integración usan "hoy" por eso.

## Cómo se verificó

- `./mvnw verify`: 111 pruebas (6 nuevas en `LiquidacionesIntegracionTest`, sobre PostgreSQL real con Testcontainers), Checkstyle y PMD sin avisos, cobertura de líneas 96,9 %.
- ms06 levantado contra un PostgreSQL 17 temporal: Flyway aplicó V4 sobre una base vacía; newman, carpeta "Liquidación de comisionistas (HU-66)": 6/6. `/docs/openapi.json` publica las tres rutas.
