package co.edu.udistrital.accionesud.portafolio.pagos;

import java.io.Serial;

/** Stripe rechazó devolver el retiro a la tarjeta: el retiro no se hace (409 REEMBOLSO_RECHAZADO). */
public class ReembolsoRechazadoException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ReembolsoRechazadoException(String mensaje) {
        super(mensaje);
    }

    public ReembolsoRechazadoException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
