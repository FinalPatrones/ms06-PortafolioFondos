# Backlog — ms06 Portafolio y Fondos

Tareas propias de este repositorio. Las globales y de interoperabilidad están en `ProyectoFinal/backlog.md`.

Estados: `[ ]` pendiente · `[~]` en curso · `[x]` hecho (con fecha).

## Hecho

- [x] 04-nov · **Código de un solo uso de depósitos y retiros** (AUD-218, apoyo de AUD-144; rama `feat/ms06/fondos/otp-deposito-retiro`, sin commit). Puerto `SegundoFactor` con el cliente de ms01 (`Ms01SegundoFactor`), `POST /fondos/otp`, usuario desde las cabeceras de inf01 y errores en problem+json. Apunte `docs/apuntes/2026-11-04-otp-deposito-retiro.md`.
- [x] 04-nov · Primer contacto (§9 de `repositorios/CLAUDE.md`): Checkstyle + PMD + JaCoCo (80 %) en `mvn verify`, `Makefile`, `.github/workflows/calidad.yml`, `docs/` (backlog, apuntes, `pr/` ignorada), Postman y OpenAPI con springdoc.

## Pendiente

- [x] AUD-143 y AUD-144: hechos en el Sprint 4 (S4-01 y S4-02, sección de abajo); `SaldoActualizado` sale por outbox en depósitos y retiros (`FondosServicio`).
- [x] 08-nov · Payloads de `SaldoActualizado` y `PortafolioActualizado` documentados en `contratos.md` para ms13 (Gateway tiempo real), ms08 y ms10 (rama `docs/ms06/eventos/payload-saldo-portafolio`).
- [ ] Prueba de integración del depósito y el retiro con el código, cuando existan los endpoints (hoy la colección valida el código directo contra ms01 con la referencia que arma ms06).
- [ ] inf04: `location ^~ /ms06/docs/` en `nginx/acciones-ud-docs.conf` y el enlace en el índice `/docs/` (§10). `/api/fondos` ya llega a ms06.
- [ ] Decidir si un comisionista puede depositar o retirar por un cliente (escenario 6). Hoy solo el `INVERSIONISTA` ACTIVO.

## 2026-11-05 · Sprint 4 (rama `feat/ms06/fondos/libro-contable-saga`)
- [x] S4-01 modelo 3FN · S4-02 depósito y retiro con OTP · S4-03 comisión 2 % y 60/40.
- [x] S4-08 liquidación y compensación con inbox · S4-10 portafolio valorizado y saldo.
- [ ] Conciliación con Alpaca, liquidación de comisionistas, colección Postman de la saga.
