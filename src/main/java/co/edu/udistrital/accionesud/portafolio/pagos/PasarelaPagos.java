package co.edu.udistrital.accionesud.portafolio.pagos;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Puerto hacia la pasarela de pagos (Stripe, a través de ms11): el dinero de los depósitos
 * entra por Stripe Checkout. Los retiros salen por transferencia del custodio (Alpaca), no
 * por Stripe. ms06 sigue siendo el único que mueve saldo; ms11 solo habla con Stripe.
 */
public interface PasarelaPagos {

    /**
     * Crea el depósito pendiente y su sesión de Checkout.
     *
     * @throws PagosNoDisponiblesException si ms11 o Stripe no responden o Stripe no está configurado
     */
    CheckoutDeposito crearCheckout(UUID usuarioId, BigDecimal monto);

    /**
     * Estado del depósito en Stripe para la pantalla de regreso.
     *
     * @throws co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException NO_ENCONTRADO si no
     *     existe o es de otro usuario
     */
    EstadoDeposito consultar(UUID usuarioId, UUID depositoId);

    /** El custodio rechazó la transferencia de un depósito por Stripe: el pago vuelve a la tarjeta. */
    void devolverDeposito(UUID usuarioId, UUID depositoId, String motivo);

    /** Sesión de Checkout creada. */
    record CheckoutDeposito(UUID depositoId, String url) {
    }

    /** Depósito visto desde Stripe: pendiente, pagado, fallido, vencido o rechazado. */
    record EstadoDeposito(UUID depositoId, String estado, BigDecimal monto, String motivoFallo) {
    }
}
