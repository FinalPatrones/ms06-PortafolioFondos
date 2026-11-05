package co.edu.udistrital.accionesud.portafolio.web;

import java.io.Serial;

/** La petición no trae un {@code X-Usuario-Id} válido: no pasó por inf01 (401). */
public class SinUsuarioException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public SinUsuarioException() {
        super("Falta el usuario autenticado");
    }

    public SinUsuarioException(Throwable causa) {
        super("Falta el usuario autenticado", causa);
    }
}
