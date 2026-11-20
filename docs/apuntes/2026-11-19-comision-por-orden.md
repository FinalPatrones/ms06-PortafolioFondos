# Comisión cobrada por orden para ms12

19-nov-2026 · rama `feat/ms06/comisiones/consulta-por-orden`

La ficha del cliente del comisionista muestra "Para usted / Para el cliente" en las órdenes firmadas (revisión del 18-nov). El frontend lo estimaba con 2 % y 40/60, pero el porcentaje es configurable por mercado y el reparto también.

- `GET /interno/comisiones/ordenes?ids=` (solo red backend) devuelve por orden la suma de las comisiones de sus ejecuciones: `base`, `porcentaje`, `total`, `parteAccionesUd`, `parteComisionista`. Las órdenes sin ejecutar no aparecen. Hasta 200 ids.
- Lo consume ms12 en `GET /asesoria/ordenes` (rama `feat/ms12/asesoria/reparto-real-comision`).

Verificación: `./mvnw verify`; `LibroIntegracionTest` comprueba la suma de una compra con dos ejecuciones parciales.
