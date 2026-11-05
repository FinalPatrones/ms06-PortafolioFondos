package co.edu.udistrital.accionesud.portafolio.dominio;

import java.io.Serial;

/**
 * Regla de negocio incumplida. Lleva un código estable que el cliente puede leer
 * ({@code FONDOS_INSUFICIENTES}, {@code ACCIONES_INSUFICIENTES}, {@code NO_ENCONTRADO}…).
 */
public class OperacionRechazadaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String FONDOS_INSUFICIENTES = "FONDOS_INSUFICIENTES";
    public static final String ACCIONES_INSUFICIENTES = "ACCIONES_INSUFICIENTES";
    public static final String NO_ENCONTRADO = "NO_ENCONTRADO";
    public static final String DATOS_INVALIDOS = "DATOS_INVALIDOS";
    public static final String SIN_PERMISO = "SIN_PERMISO";

    private final String codigo;

    public OperacionRechazadaException(String codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public String getCodigo() {
        return codigo;
    }
}
