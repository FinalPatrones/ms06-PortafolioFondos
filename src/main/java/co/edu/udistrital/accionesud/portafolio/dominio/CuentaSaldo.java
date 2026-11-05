package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Saldo del usuario: el total es disponible + reservado y no se guarda. */
public record CuentaSaldo(UUID usuarioId, String moneda, BigDecimal disponible, BigDecimal reservado,
        Instant actualizadaEn) {

    public static CuentaSaldo vacia(UUID usuarioId, Instant ahora) {
        return new CuentaSaldo(usuarioId, "USD", Montos.dinero(BigDecimal.ZERO), Montos.dinero(BigDecimal.ZERO),
            ahora);
    }

    public BigDecimal total() {
        return disponible.add(reservado);
    }

    /** Suma (o resta, con signo negativo) a cada parte. */
    public CuentaSaldo mover(BigDecimal deltaDisponible, BigDecimal deltaReservado, Instant ahora) {
        return new CuentaSaldo(usuarioId, moneda, Montos.dinero(disponible.add(deltaDisponible)),
            Montos.dinero(reservado.add(deltaReservado)), ahora);
    }
}
