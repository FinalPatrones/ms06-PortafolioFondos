package co.edu.udistrital.accionesud.portafolio.eventos;

import java.io.Serial;

/** El evento no cumple el contrato: reintentarlo no lo arregla, va a la DLQ. */
public class EventoInvalidoException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public EventoInvalidoException(String mensaje) {
        super(mensaje);
    }

    public EventoInvalidoException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
