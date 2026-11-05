package co.edu.udistrital.accionesud.portafolio.otp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Puerto del segundo factor de los depósitos y retiros (S4-02 · AUD-218). El código se
 * ata a la operación y al monto: uno pedido para retirar USD 100 no sirve para retirar
 * USD 1 000, ni para depositar. Se consume al validarlo.
 *
 * <p>Uso en los endpoints de depósito y retiro (AUD-144): primero la llave de
 * idempotencia (un reintento de una operación ya hecha devuelve su resultado sin pedir
 * otro código, porque el primero ya se consumió), después {@link #verificar} y solo
 * entonces la transferencia en ms05 y el movimiento en el libro.
 */
public interface SegundoFactor {

    /**
     * Pide a ms01 que envíe un código para la operación y el monto.
     *
     * @throws OtpRechazadoException si ms01 lo rechaza (cuenta que no opera, espera entre envíos)
     * @throws IdentidadNoDisponibleException si ms01 o ms08 no responden
     */
    DesafioOtp solicitar(UUID usuarioId, OperacionFondos operacion, BigDecimal monto);

    /**
     * Valida y consume el código. No devuelve nada si es correcto.
     *
     * @throws OtpRechazadoException código incorrecto, vencido, ya usado, intentos agotados o cuenta que no opera
     * @throws IdentidadNoDisponibleException si ms01 no responde: la operación no se hace
     */
    void verificar(UUID usuarioId, OperacionFondos operacion, BigDecimal monto, String codigo);

    /** {@code USD:150.00}: la referencia que ata el código al monto (siempre con 2 decimales). */
    static String referencia(BigDecimal monto) {
        return "USD:" + monto.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
