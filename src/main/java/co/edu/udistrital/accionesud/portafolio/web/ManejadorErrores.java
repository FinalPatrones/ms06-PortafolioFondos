package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.custodio.CustodioNoDisponibleException;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.otp.IdentidadNoDisponibleException;
import co.edu.udistrital.accionesud.portafolio.otp.OtpRechazadoException;
import co.edu.udistrital.accionesud.portafolio.pagos.PagosNoDisponiblesException;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Traduce las excepciones a respuestas RFC 9457 (application/problem+json), como ms01. */
@RestControllerAdvice
public class ManejadorErrores {

    private static final Logger LOG = LoggerFactory.getLogger(ManejadorErrores.class);
    private static final String CODIGO = "codigo";

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail datosInvalidos(MethodArgumentNotValidException e) {
        Map<String, String> errores = new TreeMap<>();
        for (FieldError campo : e.getBindingResult().getFieldErrors()) {
            errores.merge(campo.getField(), campo.getDefaultMessage(), (a, b) -> a + "; " + b);
        }
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Datos inválidos");
        problema.setProperty("errores", errores);
        return problema;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail cuerpoIlegible() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "El cuerpo no es un JSON válido");
    }

    @ExceptionHandler(SinUsuarioException.class)
    ProblemDetail sinUsuario(SinUsuarioException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage());
    }

    /** 401 con {@code intentosRestantes}, 403, o 429 con {@code Retry-After} y {@code reintentarEn}. */
    @ExceptionHandler(OtpRechazadoException.class)
    ResponseEntity<ProblemDetail> otpRechazado(OtpRechazadoException e) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(e.getEstado(), e.getMessage());
        ResponseEntity.BodyBuilder respuesta = ResponseEntity.status(e.getEstado());
        if (e.getIntentosRestantes() != null) {
            problema.setProperty("intentosRestantes", e.getIntentosRestantes());
        }
        if (e.getReintentarEn() != null) {
            long segundos = Math.max(1, e.getReintentarEn().toSeconds());
            problema.setProperty("reintentarEn", segundos);
            respuesta.header(HttpHeaders.RETRY_AFTER, Long.toString(segundos));
        }
        return respuesta.body(problema);
    }

    /** Regla de negocio: 404, 403, 409 o 422 según el código, que viaja en {@code codigo}. */
    @ExceptionHandler(OperacionRechazadaException.class)
    ProblemDetail rechazada(OperacionRechazadaException e) {
        HttpStatus estado = switch (e.getCodigo()) {
            case OperacionRechazadaException.NO_ENCONTRADO -> HttpStatus.NOT_FOUND;
            case OperacionRechazadaException.SIN_PERMISO -> HttpStatus.FORBIDDEN;
            case OperacionRechazadaException.DATOS_INVALIDOS -> HttpStatus.UNPROCESSABLE_CONTENT;
            case OperacionRechazadaException.DEPOSITO_POR_STRIPE -> HttpStatus.GONE;
            default -> HttpStatus.CONFLICT;
        };
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(estado, e.getMessage());
        problema.setProperty(CODIGO, e.getCodigo());
        return problema;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail parametroInvalido(MethodArgumentTypeMismatchException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Parámetro inválido: " + e.getName());
    }

    @ExceptionHandler(IdentidadNoDisponibleException.class)
    ProblemDetail identidadNoDisponible(IdentidadNoDisponibleException e) {
        LOG.error("Fallo la llamada a ms01 por el código de verificación: {}",
            e.getCause() == null ? "" : e.getCause().getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** ms11 o Stripe no respondieron: no se movió dinero. */
    @ExceptionHandler(PagosNoDisponiblesException.class)
    ProblemDetail pagosNoDisponibles(PagosNoDisponiblesException e) {
        LOG.error("Fallo la llamada a ms11 (pagos): {}", e.getCause() == null ? "" : e.getCause().getMessage());
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        problema.setProperty(CODIGO, "PAGOS_NO_DISPONIBLES");
        return problema;
    }

    /** ms05 no respondió: no se sabe qué está liquidado y el retiro no se hace. */
    @ExceptionHandler(CustodioNoDisponibleException.class)
    ProblemDetail custodioNoDisponible(CustodioNoDisponibleException e) {
        LOG.error("Fallo la llamada a ms05 (transferencias): {}",
            e.getCause() == null ? "" : e.getCause().getMessage());
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        problema.setProperty(CODIGO, "CUSTODIO_NO_DISPONIBLE");
        return problema;
    }
}
