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
    /** Supera el monto diario que acepta el custodio (Alpaca sandbox: USD 50.000). */
    public static final String LIMITE_DIARIO = "LIMITE_DIARIO";
    /** Ya hizo las operaciones permitidas hoy (Alpaca: una transferencia ACH por día hábil y sentido). */
    public static final String LIMITE_OPERACIONES = "LIMITE_OPERACIONES";
    /** El depósito con código ya no existe: se paga con tarjeta en Stripe Checkout (410). */
    public static final String DEPOSITO_POR_STRIPE = "DEPOSITO_POR_STRIPE";
    /** Parte del saldo viene de depósitos que el custodio aún no liquida: no se puede retirar todavía. */
    public static final String FONDOS_EN_LIQUIDACION = "FONDOS_EN_LIQUIDACION";

    private final String codigo;

    public OperacionRechazadaException(String codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public OperacionRechazadaException(String codigo, String mensaje, Throwable causa) {
        super(mensaje, causa);
        this.codigo = codigo;
    }

    public String getCodigo() {
        return codigo;
    }
}
