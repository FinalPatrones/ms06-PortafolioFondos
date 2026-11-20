# Filtro `ticker` en `GET /fondos/movimientos`

19-nov-2026 · rama `feat/ms06/fondos/filtro-ticker-movimientos`

El portafolio del frontend tiene un "Desglose" por posición que lista cada compra con su precio y su variación (revisión del 18-nov). Pedía `tipo=COMPRA&tamano=100` y filtraba por ticker en el navegador, así que con más de 100 compras en total el desglose de una acción podía quedar incompleto.

- `GET /fondos/movimientos` acepta `ticker` (sin importar mayúsculas); se combina con `tipo`, `desde`, `hasta` y la paginación.
- `LecturasDb02.movimientos` filtra en SQL (`ticker = :ticker`) sobre db02.

Verificación: `./mvnw verify`; `LecturasDb02IntegracionTest.movimientosDeUnTicker` y la consulta con `ticker` en `LibroIntegracionTest`.
