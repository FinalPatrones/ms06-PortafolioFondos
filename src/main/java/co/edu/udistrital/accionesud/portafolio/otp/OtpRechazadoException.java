package co.edu.udistrital.accionesud.portafolio.otp;

import java.io.Serial;
import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * ms01 rechazó la solicitud o la validación del código. Lleva el estado que se le
 * responde al cliente (401 incorrecto o vencido, 403 cuenta que no opera, 429 espera o
 * intentos agotados) con el mensaje de ms01, que no incluye el código.
 */
public class OtpRechazadoException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final HttpStatus estado;
    private final Integer intentosRestantes;
    private final Duration reintentarEn;

    public OtpRechazadoException(HttpStatus estado, String mensaje, Integer intentosRestantes,
            Duration reintentarEn) {
        super(mensaje);
        this.estado = estado;
        this.intentosRestantes = intentosRestantes;
        this.reintentarEn = reintentarEn;
    }

    public HttpStatus getEstado() {
        return estado;
    }

    /** Solo en un código incorrecto (401). */
    public Integer getIntentosRestantes() {
        return intentosRestantes;
    }

    /** Solo en la espera entre envíos (429 con Retry-After). */
    public Duration getReintentarEn() {
        return reintentarEn;
    }
}
