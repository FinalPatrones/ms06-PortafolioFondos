package co.edu.udistrital.accionesud.portafolio.custodio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Puerto hacia el custodio (Alpaca, a través de ms05): cuánto deja retirar y en qué va la
 * transferencia de cada depósito o retiro. Alpaca retiene los depósitos ACH unos días aunque
 * estén completos; en ese tiempo rechaza (403) las transferencias de salida.
 */
public interface Custodio {

    /**
     * Efectivo que Alpaca deja retirar ya al usuario y cuándo se libera su retención más próxima.
     *
     * @throws CustodioNoDisponibleException si ms05 o Alpaca no responden
     */
    RetirableCustodio retirable(UUID usuarioId);

    /**
     * Estado de las transferencias de los movimientos dados. Los que ms05 aún no registró no
     * vienen en el mapa.
     *
     * @throws CustodioNoDisponibleException si ms05 no responde
     */
    Map<UUID, EstadoTransferencia> estados(Collection<UUID> movimientoIds);

    /**
     * Lo retirable según Alpaca: {@code efectivo} es null si el broker no lo informa (simulado,
     * sin límite); {@code liberaEn} es null si no hay depósitos retenidos.
     */
    record RetirableCustodio(BigDecimal efectivo, Instant liberaEn) {
    }

    /** Transferencia en el custodio: PENDIENTE, ENVIADA, COMPLETADA o RECHAZADA. */
    record EstadoTransferencia(UUID movimientoId, String estado) {

        public static final String PENDIENTE = "PENDIENTE";
        public static final String COMPLETADA = "COMPLETADA";
        public static final String RECHAZADA = "RECHAZADA";

        /** El dinero ya está en (o salió de) la cuenta del custodio. */
        public boolean liquidada() {
            return COMPLETADA.equals(estado);
        }

        /** El custodio la rechazó: ms06 la revierte con TransferenciaRechazada. */
        public boolean rechazada() {
            return RECHAZADA.equals(estado);
        }
    }
}
