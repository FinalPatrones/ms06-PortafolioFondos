# Backlog — ms06 Portafolio y Fondos

Tareas propias de este repositorio. Las globales y de interoperabilidad están en `ProyectoFinal/backlog.md`.

Estados: `[ ]` pendiente · `[~]` en curso · `[x]` hecho (con fecha).

## Hecho

- [x] 28-nov · **El comisionista ve sus liquidaciones (HU-66):** `GET /comisionistas/me/liquidaciones/pendiente?hasta=`, `GET /comisionistas/me/liquidaciones` y `/{id}` (solo lo suyo; 404 si es de otro; sin `registradaPor`). Evento `ComisionistaLiquidado` por el outbox al registrar el pago (sin bindings nuevos: el Shovel copia `#`). `/interno/comisiones/ordenes` agrega `parteLiquidada` y `liquidacionId` para que ms12 muestre `LIQUIDADA`. Rama `feat/ms06/comisiones/liquidaciones-del-comisionista`. Apunte `2026-11-28-liquidaciones-del-comisionista.md`.
- [x] 27-nov · **Liquidación de comisionistas (HU-66 · RF-54 · CU-31):** `GET /admin/comisiones/liquidaciones/pendientes?hasta=` (cierre por comisionista, cliente y orden), `POST /admin/comisiones/liquidaciones` (pago con fecha y referencia; 409 `SIN_COMISIONES_PENDIENTES`, `TOTAL_DESACTUALIZADO`, `REFERENCIA_REPETIDA`), historial y detalle. V4: columnas de la liquidación, triggers que la vuelven definitiva. Rama `feat/ms06/comisiones/liquidacion-comisionistas`. Apunte `2026-11-27-liquidacion-comisionistas.md`.
- [x] 25-nov · **Retiros por transferencia, solo de lo liquidado:** el retiro ya no reembolsa a la tarjeta (sale completo por el custodio). `GET /fondos/retiros/disponible` y la validación del retiro (también al pedir el código) no pasan del `cash_withdrawable` real de Alpaca (retiene los depósitos ACH unos días), preguntando a ms05 (`GET /interno/cuentas/{id}/retirable`), con la fecha de liberación; 409 `FONDOS_EN_LIQUIDACION`, 503 `CUSTODIO_NO_DISPONIBLE`. El detalle de depósitos y retiros trae `transferencia`. Se quitan `/fondos/retiros/reembolsable` y `REEMBOLSO_RECHAZADO`. Puerto `Custodio` con `Ms05Transferencias` (`MS05_URL`). Rama `feat/ms06/fondos/retiros-por-transferencia`. Apunte `2026-11-25-retiros-por-transferencia.md`.
- [x] 25-nov · **Depósitos y retiros con Stripe (ms11):** `POST /fondos/depositos/checkout`, `GET /fondos/depositos/{id}`, `GET /fondos/retiros/reembolsable`; acreditación idempotente `POST /interno/fondos/depositos` (409 `LIMITE_*` → ms11 devuelve el pago) y reversos `POST /interno/fondos/reversos`; retiro con reembolso a la tarjeta (`aTarjeta`/`porTransferencia`, rollback si Stripe lo rechaza); el depósito con código y su OTP responden 410 `DEPOSITO_POR_STRIPE`; un depósito por Stripe rechazado por el custodio se devuelve a la tarjeta. Puerto `PasarelaPagos` con `Ms11Pagos`. Rama `feat/ms06/fondos/depositos-stripe`. Apunte `2026-11-25-depositos-stripe.md`.
- [x] 19-nov · Filtro `ticker` en `GET /fondos/movimientos` para el desglose de compras del portafolio. Rama `feat/ms06/fondos/filtro-ticker-movimientos`.
- [x] 19-nov · `GET /interno/comisiones/ordenes` con la comisión real por orden y su reparto, para ms12. Rama `feat/ms06/comisiones/consulta-por-orden`.

- [x] 15-nov · **Fondo de Acciones UD:** cuenta de la plataforma (`fondo_cuenta`) y libro append-only (`fondo_movimiento`, V3) con la parte de Acciones UD de cada comisión, saldo encadenado, secuencia sin huecos, origen (orden, usuario, comisionista) y carga de lo cobrado antes. `GET /admin/comisiones/fondo`, `/movimientos` y `/movimientos.csv` para ADMINISTRADOR y JUNTA_DIRECTIVA, con verificación de consistencia. Rama `feat/ms06/fondo/fondo-acciones-ud`. Apunte `2026-11-15-fondo-acciones-ud.md`.
- [x] 09-nov · Compensación de fondos (`TransferenciaRechazada` → `REVERSO_DEPOSITO`/`REVERSO_RETIRO`) y límites del custodio (USD 50.000 y una operación por día hábil y sentido) al pedir el código y al confirmar. Rama `fix/ms06/fondos/compensacion-y-limites`. Apunte `2026-11-09-compensacion-y-limites.md`.
- [x] 04-nov · **Código de un solo uso de depósitos y retiros** (AUD-218, apoyo de AUD-144; rama `feat/ms06/fondos/otp-deposito-retiro`, sin commit). Puerto `SegundoFactor` con el cliente de ms01 (`Ms01SegundoFactor`), `POST /fondos/otp`, usuario desde las cabeceras de inf01 y errores en problem+json. Apunte `docs/apuntes/2026-11-04-otp-deposito-retiro.md`.
- [x] 04-nov · Primer contacto (§9 de `repositorios/CLAUDE.md`): Checkstyle + PMD + JaCoCo (80 %) en `mvn verify`, `Makefile`, `.github/workflows/calidad.yml`, `docs/` (backlog, apuntes, `pr/` ignorada), Postman y OpenAPI con springdoc.

## Pendiente

- [x] AUD-143 y AUD-144: hechos en el Sprint 4 (S4-01 y S4-02, sección de abajo); `SaldoActualizado` sale por outbox en depósitos y retiros (`FondosServicio`).
- [x] 08-nov · **AUD-152: lecturas pesadas desde db02** (rama `feat/ms06/portafolio/lecturas-db02`): `LecturasDb02` con pool propio de solo lectura (`readOnlyMode=always`); saldo, reservas, validaciones y detalle de un movimiento siguen en db01. Sin `DB02_*` lee del primario. Apunte `docs/apuntes/2026-11-08-lecturas-db02.md`. Depende de inf05 `feat/inf05/bases-datos/db02-ms06` para recibir `DB02_*` en la VPS.
- [ ] AUD-143 (Alejo): modelo en 3FN (cuentas, movimientos, reservas, posiciones) con Flyway en `bd_portafolio`.
- [ ] AUD-144 (Alejo): `POST /fondos/depositos` y `/fondos/retiros` con `Idempotency-Key`, llamando a `SegundoFactor.verificar` antes de ms05 (orden en `contratos.md`), y `SaldoActualizado` por outbox.

- [ ] Prueba de integración del depósito y el retiro con el código, cuando existan los endpoints (hoy la colección valida el código directo contra ms01 con la referencia que arma ms06).
- [ ] inf04: `location ^~ /ms06/docs/` en `nginx/acciones-ud-docs.conf` y el enlace en el índice `/docs/` (§10). `/api/fondos` ya llega a ms06.
- [ ] Decidir si un comisionista puede depositar o retirar por un cliente (escenario 6). Hoy solo el `INVERSIONISTA` ACTIVO.

## 2026-11-05 · Sprint 4 (rama `feat/ms06/fondos/libro-contable-saga`)
- [x] S4-01 modelo 3FN · S4-02 depósito y retiro con OTP · S4-03 comisión 2 % y 60/40.
- [x] S4-08 liquidación y compensación con inbox · S4-10 portafolio valorizado y saldo.
- [ ] Conciliación con Alpaca, colección Postman de la saga.
- [x] 28-nov · Evento `ComisionistaLiquidado` (no hacía falta binding: el Shovel enlaza `#` y ms08/ms09 consumen `#` en `/soporte`).
- [x] 28-nov · `liquidacionId` y `parteLiquidada` en `/interno/comisiones/ordenes` (ms12 muestra `LIQUIDADA`).
