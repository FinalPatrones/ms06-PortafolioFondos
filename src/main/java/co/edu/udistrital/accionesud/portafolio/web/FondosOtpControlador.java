package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.otp.DesafioOtp;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.OtpRechazadoException;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.servicio.FondosServicio;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Primer paso de un depósito o retiro (HU-33 · CU-22): el usuario pide el código para
 * la operación y el monto, y lo envía después junto con la operación.
 */
@RestController
@RequestMapping("/fondos")
@Tag(name = OpenApiConfig.TAG_FONDOS)
public class FondosOtpControlador {

    private final SegundoFactor segundoFactor;
    private final FondosServicio fondos;

    public FondosOtpControlador(SegundoFactor segundoFactor, FondosServicio fondos) {
        this.segundoFactor = segundoFactor;
        this.fondos = fondos;
    }

    @Operation(summary = "Envía el código de verificación de un depósito o retiro",
        description = "ms01 envía un código de 6 dígitos al canal del MFA, válido 5 minutos y solo para esta "
            + "operación y este monto. Pedir otro reemplaza el anterior; hay que esperar 60 s entre envíos.",
        security = @SecurityRequirement(name = OpenApiConfig.JWT))
    @ApiResponse(responseCode = "202", description = "Código enviado; destino enmascarado")
    @ApiResponse(responseCode = "400", description = "Operación o monto inválido (`errores` por campo)")
    @ApiResponse(responseCode = "401", description = "Sin token (inf01)")
    @ApiResponse(responseCode = "403", description = "No es un inversionista ACTIVO (restringido o inactivo)")
    @ApiResponse(responseCode = "409", description = "No se envía el código: `LIMITE_DIARIO` (USD 50.000 por día "
        + "hábil), `LIMITE_OPERACIONES` (una operación por día hábil y sentido), `FONDOS_INSUFICIENTES` o "
        + "`FONDOS_EN_LIQUIDACION` (parte del saldo viene de depósitos que Alpaca aún no liquida)")
    @ApiResponse(responseCode = "429", description = "Antes de 60 s (Retry-After) o demasiados envíos")
    @ApiResponse(responseCode = "503", description = "ms01 o ms08 no pudieron enviar el código, o ms05 no respondió "
        + "(`CUSTODIO_NO_DISPONIBLE`)")
    @PostMapping("/otp")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DesafioOtp solicitarCodigo(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @Valid @RequestBody SolicitudOtpFondosDto solicitud) {
        exigirQuePuedaMoverFondos(usuario);
        if (solicitud.operacion() == OperacionFondos.DEPOSITO) {
            // Los depósitos se pagan con tarjeta en Stripe (que verifica al titular): no llevan código.
            throw new OperacionRechazadaException(OperacionRechazadaException.DEPOSITO_POR_STRIPE,
                "Los depósitos se pagan con tarjeta en Stripe y no necesitan código");
        }
        fondos.validarRetiro(usuario.id(), solicitud.monto());
        return segundoFactor.solicitar(usuario.id(), solicitud.operacion(), solicitud.monto());
    }

    /** Lo usan también los endpoints de depósito y retiro antes de validar el código. */
    public static void exigirQuePuedaMoverFondos(UsuarioAutenticado usuario) {
        if (!usuario.puedeMoverFondos()) {
            throw new OtpRechazadoException(HttpStatus.FORBIDDEN,
                "La cuenta no puede realizar operaciones en este momento", null, null);
        }
    }
}
