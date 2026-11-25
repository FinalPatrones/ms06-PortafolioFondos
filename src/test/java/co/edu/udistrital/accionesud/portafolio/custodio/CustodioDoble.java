package co.edu.udistrital.accionesud.portafolio.custodio;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.EstadoTransferencia;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.RetirableCustodio;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Respuestas de ms05 para el {@link Custodio} simulado de las pruebas. */
public final class CustodioDoble {

    private CustodioDoble() {
    }

    /** Alpaca no retiene nada y todo está liquidado: los retiros no esperan. */
    public static void todoLiquidado(Custodio custodio) {
        when(custodio.retirable(any())).thenReturn(new RetirableCustodio(null, null));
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
