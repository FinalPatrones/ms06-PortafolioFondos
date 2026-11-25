package co.edu.udistrital.accionesud.portafolio;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración propia de ms06 (prefijo {@code ms06}); los valores por defecto y las
 * variables de entorno están en application.properties.
 */
@ConfigurationProperties("ms06")
public record PropiedadesMs06(Ms01 ms01, Ms05 ms05, Ms11 ms11) {

    /** Cliente de los endpoints internos de ms01 (red backend). */
    public record Ms01(String url, Duration timeout) {
    }

    /** Cliente de los endpoints internos de ms05 (estado de las transferencias en Alpaca, red backend). */
    public record Ms05(String url, Duration timeout) {
    }

    /** Cliente de los endpoints internos de ms11 (pagos con Stripe, red backend). */
    public record Ms11(String url, Duration timeout) {
    }
}
