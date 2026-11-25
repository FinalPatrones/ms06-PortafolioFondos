package co.edu.udistrital.accionesud.portafolio.pagos;

import java.io.Serial;

/** ms11 o Stripe no respondieron, o Stripe no está configurado: no se mueve dinero (503). */
public class PagosNoDisponiblesException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PagosNoDisponiblesException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
