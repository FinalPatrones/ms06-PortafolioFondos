# 2026-11-28 · El comisionista ve sus liquidaciones (HU-66)

## Qué se hizo
- `GET /comisionistas/me/liquidaciones/pendiente?hasta=`: lo cobrado y aún sin pagar del comisionista, por cliente y orden (misma forma que el cierre del administrador). Sin comisiones, total 0 y fechas nulas.
- `GET /comisionistas/me/liquidaciones` (paginado, `tamano` ≤ 100) y `GET /comisionistas/me/liquidaciones/{id}`.
- `ComisionistaLiquidado` (versión 1) por el outbox, en la misma transacción que el pago.
- `/interno/comisiones/ordenes` agrega `parteLiquidada` y `liquidacionId`.

## Decisiones
- **El comisionista solo ve lo suyo.** El usuario sale de `X-Usuario-Id`. Una liquidación ajena responde 404, no 403, para no confirmar que existe.
- **Sin `registradaPor`.** El comisionista no necesita saber qué administrador registró el pago; `notas` sí se muestra (es la descripción del pago).
- **Sin cambios en inf01 ni en inf05.** inf04 ya enrutaba `/api/comisionistas/me/liquidaciones` a ms06 (prefijo más largo que `/api/comisionistas` de ms12). El backlog decía que el evento necesitaba un binding antes de publicarse; no es así: el Shovel enlaza `#` en `/critico` y ms08 y ms09 consumen `#` en `/soporte`. ms06 no publica con `mandatory`.
- **`usuarioId` y `comisionistaId` en el evento**, con el mismo valor: ms08 avisa por `usuarioId` (como `UsuarioRestringido`) y ms09 indexa la evidencia por usuario.
- **Estado por orden:** si una orden tuvo varias ejecuciones liquidadas en pagos distintos, `liquidacionId` es la más reciente y `parteLiquidada` la suma pagada; ms12 compara con `parteComisionista` para decir `LIQUIDADA` o `PARCIAL`.

## Verificación
- `./mvnw verify`: javac `-Werror`, Checkstyle, PMD, 113 pruebas (dos nuevas de integración sobre PostgreSQL 17 con Testcontainers) y cobertura de Jacoco ≥ 80 %.
- Postman: cuatro peticiones nuevas en la carpeta «Liquidación de comisionistas (HU-66)».
