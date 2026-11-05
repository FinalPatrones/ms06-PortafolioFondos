package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Reserva de la saga de ms04: FONDOS (monto) para una compra o ACCIONES (cantidad) para
 * una venta. {@code pendiente} es lo que falta por liquidar; baja con cada ejecución.
 */
public record Reserva(UUID id, UUID ordenId, UUID usuarioId, TipoReserva tipo, BigDecimal monto,
        String ticker, BigDecimal cantidad, BigDecimal pendiente, EstadoReserva estado, Instant creadaEn,
        Instant cerradaEn) {

    public enum TipoReserva {
        FONDOS,
        ACCIONES
    }

    public enum EstadoReserva {
        ACTIVA,
        CONSUMIDA,
        LIBERADA
    }

    public boolean activa() {
        return estado == EstadoReserva.ACTIVA;
    }

    /** Lo reservado al inicio (monto o cantidad). */
    public BigDecimal inicial() {
        return tipo == TipoReserva.FONDOS ? monto : cantidad;
    }

    public Reserva consumir(BigDecimal delta) {
        return new Reserva(id, ordenId, usuarioId, tipo, monto, ticker, cantidad,
            pendiente.subtract(delta).max(BigDecimal.ZERO), estado, creadaEn, cerradaEn);
    }

    /** Cierra la reserva: CONSUMIDA si se ejecutó algo, LIBERADA si no. */
    public Reserva cerrar(Instant ahora) {
        EstadoReserva fin = pendiente.compareTo(inicial()) < 0 ? EstadoReserva.CONSUMIDA : EstadoReserva.LIBERADA;
        return new Reserva(id, ordenId, usuarioId, tipo, monto, ticker, cantidad, BigDecimal.ZERO, fin, creadaEn,
            ahora);
    }
}
