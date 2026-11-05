package co.edu.udistrital.accionesud.portafolio.otp;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * {@link SegundoFactor} con los endpoints internos de ms01 (S4-02c):
 * {@code POST /interno/usuarios/{id}/otp} y {@code POST /interno/usuarios/{id}/otp/verificar}.
 * El código viaja solo en el cuerpo de la verificación y nunca se registra: los mensajes
 * de las excepciones de RestClient no incluyen el cuerpo enviado.
 */
@Component
public class Ms01SegundoFactor implements SegundoFactor {

    private static final String MENSAJE_FALLA = "No se pudo validar el código de verificación; intente de nuevo";

    private final RestClient cliente;

    @Autowired
    public Ms01SegundoFactor(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        this(construir(constructor, propiedades));
    }

    Ms01SegundoFactor(RestClient cliente) {
        this.cliente = cliente;
    }

    static RestClient construir(RestClient.Builder constructor, PropiedadesMs06 propiedades) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(propiedades.ms01().timeout());
        fabrica.setReadTimeout(propiedades.ms01().timeout());
        return constructor
            .baseUrl(propiedades.ms01().url())
            .requestFactory(fabrica)
            .build();
    }

    @Override
    public DesafioOtp solicitar(UUID usuarioId, OperacionFondos operacion, BigDecimal monto) {
        try {
            return cliente.post()
                .uri("/interno/usuarios/{id}/otp", usuarioId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("operacion", operacion.name(), "referencia", SegundoFactor.referencia(monto)))
                .retrieve()
                .body(DesafioOtp.class);
        } catch (RestClientResponseException e) {
            throw traducir(e);
        } catch (RestClientException e) {
            throw new IdentidadNoDisponibleException(MENSAJE_FALLA, e);
        }
    }

    @Override
    public void verificar(UUID usuarioId, OperacionFondos operacion, BigDecimal monto, String codigo) {
        try {
            cliente.post()
                .uri("/interno/usuarios/{id}/otp/verificar", usuarioId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("operacion", operacion.name(), "referencia", SegundoFactor.referencia(monto),
                    "codigo", codigo))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException e) {
            throw traducir(e);
        } catch (RestClientException e) {
            throw new IdentidadNoDisponibleException(MENSAJE_FALLA, e);
        }
    }

    /**
     * 401, 403, 404 y 429 son respuestas del flujo y llegan al cliente con el mensaje de
     * ms01. Lo demás (400 por un error de ms06, 5xx, 503 de ms08) es una falla: 503.
     */
    static RuntimeException traducir(RestClientResponseException e) {
        HttpStatus estado = HttpStatus.resolve(e.getStatusCode().value());
        if (estado == null) {
            return new IdentidadNoDisponibleException(MENSAJE_FALLA, e);
        }
        ProblemDetail problema = leerProblema(e);
        return switch (estado) {
            case UNAUTHORIZED -> new OtpRechazadoException(HttpStatus.UNAUTHORIZED,
                detalle(problema, "Código incorrecto o vencido"), intentosRestantes(problema), null);
            case FORBIDDEN, NOT_FOUND -> new OtpRechazadoException(HttpStatus.FORBIDDEN,
                "La cuenta no puede realizar operaciones en este momento", null, null);
            case TOO_MANY_REQUESTS -> new OtpRechazadoException(HttpStatus.TOO_MANY_REQUESTS,
                detalle(problema, "Demasiados intentos; espere e intente de nuevo"), null, reintentarEn(e));
            default -> new IdentidadNoDisponibleException(MENSAJE_FALLA, e);
        };
    }

    /** El {@code detail} de ms01 (nunca incluye el código) o el mensaje por defecto. */
    private static String detalle(ProblemDetail problema, String porDefecto) {
        return problema == null || problema.getDetail() == null ? porDefecto : problema.getDetail();
    }

    private static ProblemDetail leerProblema(RestClientResponseException e) {
        try {
            return e.getResponseBodyAs(ProblemDetail.class);
        } catch (RestClientException | IllegalStateException ignorada) {
            return null;
        }
    }

    private static Integer intentosRestantes(ProblemDetail problema) {
        if (problema == null || problema.getProperties() == null) {
            return null;
        }
        Object valor = problema.getProperties().get("intentosRestantes");
        return valor instanceof Number numero ? numero.intValue() : null;
    }

    private static Duration reintentarEn(RestClientResponseException e) {
        HttpHeaders cabeceras = e.getResponseHeaders();
        String valor = cabeceras == null ? null : cabeceras.getFirst(HttpHeaders.RETRY_AFTER);
        if (valor == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(valor.trim()));
        } catch (NumberFormatException ignorada) {
            return null;
        }
    }
}
