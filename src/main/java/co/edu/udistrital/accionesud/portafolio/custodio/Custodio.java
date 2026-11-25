package co.edu.udistrital.accionesud.portafolio.custodio;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Puerto hacia el custodio (Alpaca, a través de ms05): en qué va la transferencia de cada
 * depósito o retiro. Un depósito que Alpaca aún no liquida no se puede retirar (Alpaca
 * rechazaría la transferencia de salida).
 */
@FunctionalInterface
public interface Custodio {

    /**
     * Estado de las transferencias de los movimientos dados. Los que ms05 aún no registró no
     * vienen en el mapa.
     *
     * @throws CustodioNoDisponibleException si ms05 no responde
     */
    Map<UUID, EstadoTransferencia> estados(Collection<UUID> movimientoIds);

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
