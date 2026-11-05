package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Redondeos del libro: dinero a 2 decimales (HALF_UP, S4-03), precios a 4 y cantidades a 6. */
public final class Montos {

    public static final BigDecimal CIEN = BigDecimal.valueOf(100);

    private Montos() {
    }

    public static BigDecimal dinero(BigDecimal valor) {
        return valor.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal precio(BigDecimal valor) {
        return valor.setScale(4, RoundingMode.HALF_UP);
    }

    public static BigDecimal cantidad(BigDecimal valor) {
        return valor.setScale(6, RoundingMode.HALF_UP);
    }

    /** Porcentaje {@code pct} de {@code base}, redondeado como dinero. */
    public static BigDecimal porcentaje(BigDecimal base, BigDecimal pct) {
        return dinero(base.multiply(pct).divide(CIEN, 8, RoundingMode.HALF_UP));
    }
}
