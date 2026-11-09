package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Fila del libro inmutable. {@code monto} lleva el signo de su efecto sobre el saldo total. */
public record Movimiento(UUID id, UUID usuarioId, TipoMovimiento tipo, UUID ordenId, UUID reservaId,
        BigDecimal monto, String ticker, BigDecimal cantidad, BigDecimal precio, String referencia,
        Instant ocurridoEn) {

    public enum TipoMovimiento {
        DEPOSITO,
        RETIRO,
        COMPRA,
        VENTA,
        /** Compensación: el broker rechazó la transferencia de un depósito y se descuenta. */
        REVERSO_DEPOSITO,
        /** Compensación: el broker rechazó la transferencia de un retiro y se devuelve. */
        REVERSO_RETIRO
    }
}
