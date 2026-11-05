package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** Acciones de un usuario en un ticker. El costo promedio es solo del precio (sin comisión). */
public record Posicion(UUID usuarioId, String ticker, String mercadoCodigo, BigDecimal cantidad,
        BigDecimal cantidadReservada, BigDecimal costoPromedio, Instant actualizadaEn) {

    public static Posicion nueva(UUID usuarioId, String ticker, String mercadoCodigo, Instant ahora) {
        return new Posicion(usuarioId, ticker, mercadoCodigo, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            ahora);
    }

    public BigDecimal libre() {
        return cantidad.subtract(cantidadReservada);
    }

    /** Compra de {@code cantidadComprada} a {@code precio}: recalcula el costo promedio ponderado. */
    public Posicion comprar(BigDecimal cantidadComprada, BigDecimal precio, Instant ahora) {
        BigDecimal nueva = cantidad.add(cantidadComprada);
        BigDecimal costo = cantidad.multiply(costoPromedio).add(cantidadComprada.multiply(precio));
        return new Posicion(usuarioId, ticker, mercadoCodigo, Montos.cantidad(nueva), cantidadReservada,
            costo.divide(nueva, 4, RoundingMode.HALF_UP), ahora);
    }

    /** Venta de acciones reservadas: baja la cantidad y la reserva; el costo promedio no cambia. */
    public Posicion vender(BigDecimal cantidadVendida, Instant ahora) {
        BigDecimal reservadaNueva = cantidadReservada.subtract(cantidadVendida.min(cantidadReservada));
        return new Posicion(usuarioId, ticker, mercadoCodigo, Montos.cantidad(cantidad.subtract(cantidadVendida)),
            Montos.cantidad(reservadaNueva), costoPromedio, ahora);
    }

    public Posicion reservar(BigDecimal delta, Instant ahora) {
        return new Posicion(usuarioId, ticker, mercadoCodigo, cantidad,
            Montos.cantidad(cantidadReservada.add(delta).max(BigDecimal.ZERO)), costoPromedio, ahora);
    }
}
