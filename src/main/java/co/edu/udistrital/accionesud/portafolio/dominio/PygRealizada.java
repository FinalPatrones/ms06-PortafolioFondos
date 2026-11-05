package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;

/** Ganancia o pérdida de una venta: ingreso neto menos el costo promedio de lo vendido. */
public record PygRealizada(BigDecimal costoBase, BigDecimal ingreso, BigDecimal resultado) {
}
