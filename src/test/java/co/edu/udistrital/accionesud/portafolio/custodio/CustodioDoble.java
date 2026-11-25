package co.edu.udistrital.accionesud.portafolio.custodio;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.EstadoTransferencia;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Respuestas de ms05 para el {@link Custodio} simulado de las pruebas. */
public final class CustodioDoble {

    private CustodioDoble() {
    }

    /** Todo lo consultado ya está liquidado en Alpaca: los retiros no esperan. */
    public static void todoLiquidado(Custodio custodio) {
        todoEn(custodio, EstadoTransferencia.COMPLETADA);
    }

    /** Todo lo consultado está en el estado dado. */
    public static void todoEn(Custodio custodio, String estado) {
        when(custodio.estados(any())).thenAnswer(invocacion -> {
            Collection<UUID> ids = invocacion.getArgument(0);
            Map<UUID, EstadoTransferencia> estados = new HashMap<>();
            ids.forEach(id -> estados.put(id, new EstadoTransferencia(id, estado)));
            return estados;
        });
    }
}
