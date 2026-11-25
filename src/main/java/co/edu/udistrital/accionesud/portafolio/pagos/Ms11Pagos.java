package co.edu.udistrital.accionesud.portafolio.pagos;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * {@link PasarelaPagos} con los endpoints internos de ms11 ({@code /interno/pagos}, red backend):
 * ms11 tiene el adaptador de Stripe, el webhook firmado y la idempotencia por evento.
 */
@Component
public class Ms11Pagos implements PasarelaPagos {

    private static final String MENSAJE_FALLA = "Los pagos no están disponibles en este momento; intente más tarde";
    private static final String USUARIO_ID = "usuario_id";
    private static final String MONTO = "monto";

    private final RestClient cliente;

    @Autowired
    public Ms11Pagos(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        this(construir(constructor, propiedades));
    }

    Ms11Pagos(RestClient cliente) {
        this.cliente = cliente;
    }

    static RestClient construir(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(propiedades.ms11().timeout());
        fabrica.setReadTimeout(propiedades.ms11().timeout());
        return constructor.baseUrl(propiedades.ms11().url()).requestFactory(fabrica).build();
    }

    @Override
    public CheckoutDeposito crearCheckout(UUID usuarioId, BigDecimal monto) {
        Map<?, ?> r = llamar(() -> cliente.post().uri("/interno/pagos/depositos")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(USUARIO_ID, usuarioId.toString(), MONTO, monto.toPlainString()))
            .retrieve().body(Map.class));
        return new CheckoutDeposito(UUID.fromString(texto(r, "deposito_id")), texto(r, "url"));
    }

    @Override
    public EstadoDeposito consultar(UUID usuarioId, UUID depositoId) {
        try {
            Map<?, ?> r = cliente.get().uri("/interno/pagos/depositos/{id}?usuario_id={u}", depositoId, usuarioId)
                .retrieve().body(Map.class);
            Object motivo = r == null ? null : r.get("motivo_fallo");
            return new EstadoDeposito(depositoId, texto(r, "estado"), numero(r, MONTO),
                motivo == null ? null : motivo.toString());
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                OperacionRechazadaException noExiste = new OperacionRechazadaException(
                    OperacionRechazadaException.NO_ENCONTRADO, "El depósito no existe");
                noExiste.initCause(e);
                throw noExiste;
            }
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, e);
        } catch (RestClientException e) {
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, e);
        }
    }

    @Override
    public BigDecimal reembolsable(UUID usuarioId) {
        Map<?, ?> r = llamar(() -> cliente.get().uri("/interno/pagos/reembolsable?usuario_id={u}", usuarioId)
            .retrieve().body(Map.class));
        return numero(r, "reembolsable");
    }

    @Override
    public BigDecimal reembolsar(UUID usuarioId, UUID movimientoId, BigDecimal monto) {
        Map<String, String> cuerpo = new LinkedHashMap<>();
        cuerpo.put(USUARIO_ID, usuarioId.toString());
        cuerpo.put("movimiento_id", movimientoId.toString());
        cuerpo.put(MONTO, monto.toPlainString());
        try {
            Map<?, ?> r = cliente.post().uri("/interno/pagos/reembolsos").contentType(MediaType.APPLICATION_JSON)
                .body(cuerpo).retrieve().body(Map.class);
            return numero(r, "reembolsado");
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
                throw new ReembolsoRechazadoException(
                    "No pudimos devolver el dinero a su tarjeta; no se descontó su saldo", e);
            }
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, e);
        } catch (RestClientException e) {
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, e);
        }
    }

    @Override
    public void devolverDeposito(UUID usuarioId, UUID depositoId, String motivo) {
        llamar(() -> cliente.post().uri("/interno/pagos/depositos/{id}/devolucion", depositoId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(USUARIO_ID, usuarioId.toString(), "motivo", motivo == null ? "RECHAZO_CUSTODIO" : motivo))
            .retrieve().toBodilessEntity());
    }

    private static <T> T llamar(Supplier<T> peticion) {
        try {
            return peticion.get();
        } catch (RestClientException e) {
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, e);
        }
    }

    private static String texto(Map<?, ?> r, String clave) {
        Object valor = r == null ? null : r.get(clave);
        if (valor == null) {
            throw new PagosNoDisponiblesException(MENSAJE_FALLA, new IllegalStateException("ms11 no envió " + clave));
        }
        return valor.toString();
    }

    private static BigDecimal numero(Map<?, ?> r, String clave) {
        return new BigDecimal(texto(r, clave));
    }
}
