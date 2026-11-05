package co.edu.udistrital.accionesud.portafolio.cotizaciones;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/** Último precio por ticker para valorizar el portafolio (de ms03). */
@FunctionalInterface
public interface Precios {

    /** Solo trae los tickers que encontró; los demás quedan sin valorizar. */
    Map<String, Precio> de(Collection<String> tickers);

    /** Precio con la marca de desactualizado de ms03. */
    record Precio(BigDecimal valor, boolean desactualizado) {
    }
}
