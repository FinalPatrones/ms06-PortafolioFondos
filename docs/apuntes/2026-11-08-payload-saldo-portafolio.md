# 2026-11-08 · Payloads de `SaldoActualizado` y `PortafolioActualizado`

**Hallazgo.** ms06 ya publicaba los dos eventos por outbox (`ReservasServicio.saldoActualizado` y `LiquidacionServicio.publicarLiquidacion`), pero `contratos.md` solo los listaba, sin los campos. ms13 (Gateway tiempo real) los necesita para el mensaje `saldo` del WebSocket, y ms08 y ms10 para notificar y reportar.

**Qué se documentó** (leyendo el código, sin cambiarlo):

- El sobre plano (`eventId`, `tipo`, `version`, `productor`, `ocurridoEn`), la clave de enrutamiento (el nombre del evento) y las propiedades AMQP (`message_id`, `type`, `correlation_id` = `ordenId`).
- `SaldoActualizado`: se emite en reserva, liberación, compra, venta, depósito y retiro, con la foto completa (`disponible`, `reservado`) y el cambio con signo (`monto`, `tipoMovimiento`).
- `PortafolioActualizado`: posición resultante del ticker al liquidar, con `pygRealizada` solo en ventas.

**Relacionado.** inf05 enlazaba `SaldoActualizado` pero no `PortafolioActualizado` a la cola `ms13.eventos`, aunque los contratos de ms06 y de ms13 lo listan. Se corrigió en inf05 (`fix/inf05/bases-datos/ms13-portafolio-actualizado`).
