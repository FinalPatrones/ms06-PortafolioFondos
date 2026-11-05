package co.edu.udistrital.accionesud.portafolio.dominio;

import java.math.BigDecimal;
import java.util.UUID;

/** Desglose de la comisión de una ejecución, con los parámetros congelados (S4-03). */
public record ComisionCobrada(BigDecimal base, BigDecimal porcentaje, BigDecimal total,
        BigDecimal parteAccionesUd, BigDecimal parteComisionista, UUID comisionistaId) {
}
