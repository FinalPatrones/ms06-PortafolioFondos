package co.edu.udistrital.accionesud.portafolio.custodio;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;

/**
 * {@link Custodio} con {@code GET /interno/transferencias} de ms05 (red backend). Es solo de
 * lectura y no lleva token: inf01 no publica /interno.
 */
@Component
public class Ms05Transferencias implements Custodio {

    private static final String MENSAJE_FALLA =
        "No pudimos confirmar sus fondos con el bróker en este momento; intente más tarde";

    private final RestClient cliente;

    @Autowired
    public Ms05Transferencias(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        this(construir(constructor, propiedades));
    }

    Ms05Transferencias(RestClient cliente) {
        this.cliente = cliente;
    }

    static RestClient construir(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(propiedades.ms05().timeout());
        fabrica.setReadTimeout(propiedades.ms05().timeout());
        return constructor.baseUrl(propiedades.ms05().url()).requestFactory(fabrica).build();
    }

    @Override
    public Map<UUID, EstadoTransferencia> estados(Collection<UUID> movimientoIds) {
        if (movimientoIds.isEmpty()) {
            return new HashMap<>();
        }
        Respuesta r;
        try {
            r = cliente.get().uri(u -> uri(u, movimientoIds)).retrieve().body(Respuesta.class);
        } catch (RestClientException e) {
            throw new CustodioNoDisponibleException(MENSAJE_FALLA, e);
        }
        if (r == null || r.transferencias() == null) {
            throw new CustodioNoDisponibleException(MENSAJE_FALLA,
                new IllegalStateException("ms05 no envió transferencias"));
        }
        return r.transferencias().stream().collect(Collectors.toMap(Transferencia::movimientoId,
            t -> new EstadoTransferencia(t.movimientoId(), t.estado()), (a, b) -> b, HashMap::new));
    }

    private static URI uri(UriBuilder u, Collection<UUID> ids) {
        UriBuilder ruta = u.path("/interno/transferencias");
        for (UUID id : ids) {
            ruta = ruta.queryParam("movimiento_id", id);
        }
        return ruta.build();
    }

    /** Cuerpo de ms05. */
    record Respuesta(List<Transferencia> transferencias) {
    }

    /** Una transferencia según ms05 (se ignoran los demás campos). */
    record Transferencia(UUID movimientoId, String estado) {
    }
}
