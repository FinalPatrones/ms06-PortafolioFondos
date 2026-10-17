# Contratos — ms06 Portafolio y Fondos

> **Estado: borrador.** Solo se enuncian los endpoints y eventos que debe tener el servicio. Los esquemas de petición y respuesta, los códigos de error y el versionado se definirán durante el desarrollo.

**Convenciones de rutas**

- Las rutas públicas se exponen como `/api/<ruta>` a través de inf01 (Nginx) y requieren el JWT emitido por ms01.
- `/interno/*` solo existe en la red `backend`; nunca se publica en inf01.

## Endpoints REST

| Método | Ruta | Acceso | Descripción |
|---|---|---|---|
| GET | `/portafolio` | JWT | Posiciones con valorización y porcentaje de ganancia o pérdida. |
| GET | `/portafolio/posiciones/{ticker}` | JWT | Detalle de una posición. |
| GET | `/fondos/saldo` | JWT | Saldo disponible, reservado y total. |
| GET | `/fondos/movimientos` | JWT | Libro de movimientos con filtros. |
| GET | `/fondos/movimientos/{id}` | JWT | Desglose: valor, comisión de Acciones UD y comisión del comisionista. |
| GET | `/pyg?desde=&hasta=` | JWT | Ganancias y pérdidas en el periodo. |
| GET | `/comisionistas/me/liquidaciones` | JWT · comisionista | Liquidación del comisionista autenticado. |
| GET, PUT | `/admin/comisiones/parametros` | JWT · administrador | Porcentaje por mercado y división Acciones UD / comisionista. |
| POST | `/interno/fondos/validar` | Interno (ms04) | Valida fondos (compra) o acciones (venta). |
| POST | `/interno/comisiones/calcular` | Interno (ms04) | Calcula la comisión de una orden. |
| POST, DELETE | `/interno/reservas` | Interno (ms04) | Crea o libera una reserva de saldo (saga). |

## Eventos publicados (RabbitMQ, con outbox)

| Evento | Canal | Consumidores |
|---|---|---|
| `SaldoActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `PortafolioActualizado` | `/critico` → `/soporte` | ms08, ms10, ms13 |
| `ComisionLiquidada` | `/critico` → `/soporte` | ms09, ms10 |

## Eventos consumidos (con inbox por `event_id`)

| Evento | Publicador | Efecto en ms06 |
|---|---|---|
| `OrdenEjecutada` / `OrdenEjecucionParcial` | ms05 | Liquida: posición, movimiento y comisión. |
| `OrdenRechazada` | ms05 | Libera la reserva (compensación). |
| `OrdenCancelada` | ms04 | Libera la reserva. |

## Datos leídos de otros servicios

| Recurso | Almacén | Uso |
|---|---|---|
| `cot:{ticker}` | db04 (de ms03) | Valorizar posiciones. |
