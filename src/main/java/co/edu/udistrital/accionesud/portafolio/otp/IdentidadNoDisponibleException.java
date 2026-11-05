package co.edu.udistrital.accionesud.portafolio.otp;

import java.io.Serial;

/** ms01 (o ms08, al enviar) no respondió o falló: la operación no se hace (503). */
public class IdentidadNoDisponibleException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public IdentidadNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
