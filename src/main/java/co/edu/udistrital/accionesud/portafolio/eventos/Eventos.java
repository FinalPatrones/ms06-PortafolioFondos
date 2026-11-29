package co.edu.udistrital.accionesud.portafolio.eventos;

import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable.EventoOutbox;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Escribe los eventos de ms06 en {@code outbox}, en la transacción del cambio. El sobre
 * es plano (contratos de eventos §1.2): {@code eventId}, {@code tipo}, {@code version},
 * {@code productor} y {@code ocurridoEn} al mismo nivel que los datos.
 */
@Component
public class Eventos {

    public static final String PRODUCTOR = "ms06";
    public static final String SALDO_ACTUALIZADO = "SaldoActualizado";
    public static final String PORTAFOLIO_ACTUALIZADO = "PortafolioActualizado";
    public static final String COMISION_LIQUIDADA = "ComisionLiquidada";
    public static final String FONDOS_DEPOSITADOS = "FondosDepositados";
    public static final String FONDOS_RETIRADOS = "FondosRetirados";
    public static final String COMISIONISTA_LIQUIDADO = "ComisionistaLiquidado";

    private final LibroContable libro;
    private final JsonMapper json;

    public Eventos(LibroContable libro, JsonMapper json) {
        this.libro = libro;
        this.json = json;
    }

    public UUID publicar(String tipo, String agregadoTipo, UUID agregadoId, Map<String, Object> datos,
            Instant ocurridoEn) {
        UUID id = UUID.randomUUID();
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("eventId", id.toString());
        cuerpo.put("tipo", tipo);
        cuerpo.put("version", 1);
        cuerpo.put("productor", PRODUCTOR);
        cuerpo.put("ocurridoEn", ocurridoEn.toString());
        cuerpo.putAll(datos);
        libro.insertarOutbox(new EventoOutbox(id, agregadoTipo, agregadoId, tipo, json.writeValueAsString(cuerpo),
            ocurridoEn));
        return id;
    }
}
