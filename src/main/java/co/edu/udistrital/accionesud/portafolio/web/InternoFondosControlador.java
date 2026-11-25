package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.servicio.FondosServicio;
import co.edu.udistrital.accionesud.portafolio.web.Respuestas.MovimientoDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lo que ms11 avisa de Stripe, por la red backend (inf01 no publica /interno): un depósito
 * pagado se acredita y un contracargo, un reembolso hecho desde Stripe o un reembolso a la
 * tarjeta que falló se revierten. Todo es idempotente: ms11 reintenta si ms06 no responde.
 */
@RestController
@RequestMapping("/interno/fondos")
@Tag(name = OpenApiConfig.TAG_INTERNO)
public class InternoFondosControlador {

    private final FondosServicio fondos;

    public InternoFondosControlador(FondosServicio fondos) {
        this.fondos = fondos;
    }

    @Operation(summary = "Acredita un depósito que Stripe confirmó (idempotente por depositoId)")
    @ApiResponse(responseCode = "201", description = "Depósito acreditado")
    @ApiResponse(responseCode = "200", description = "Ya estaba acreditado")
    @ApiResponse(responseCode = "409", description = "LIMITE_DIARIO o LIMITE_OPERACIONES: ms11 devuelve el pago")
    @PostMapping("/depositos")
    public ResponseEntity<MovimientoDto> acreditar(@Valid @RequestBody AcreditacionDto cuerpo) {
        FondosServicio.Acreditacion a = fondos.acreditarDeposito(cuerpo.depositoId(), cuerpo.usuarioId(),
            cuerpo.monto());
        return ResponseEntity.status(a.nuevo() ? HttpStatus.CREATED : HttpStatus.OK)
            .body(MovimientoDto.de(a.movimiento()));
    }

    @Operation(summary = "Revierte un depósito o un retiro por un evento de Stripe (idempotente por referencia)")
    @ApiResponse(responseCode = "200", description = "Reverso registrado (o el ya existente)")
    @ApiResponse(responseCode = "404", description = "No hay depósito o retiro que revertir")
    @ApiResponse(responseCode = "422", description = "tipo no es DEPOSITO ni RETIRO, o falta su id")
    @PostMapping("/reversos")
    public MovimientoDto revertir(@Valid @RequestBody ReversoDto cuerpo) {
        TipoMovimiento tipo = switch (cuerpo.tipo()) {
            case "DEPOSITO" -> TipoMovimiento.DEPOSITO;
            case "RETIRO" -> TipoMovimiento.RETIRO;
            default -> throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS,
                "tipo debe ser DEPOSITO o RETIRO");
        };
        UUID original = tipo == TipoMovimiento.DEPOSITO ? cuerpo.depositoId() : cuerpo.movimientoId();
        if (original == null) {
            throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS,
                tipo == TipoMovimiento.DEPOSITO ? "falta depositoId" : "falta movimientoId");
        }
        return MovimientoDto.de(fondos.revertirPorPago(cuerpo.usuarioId(), tipo, cuerpo.depositoId(),
            cuerpo.movimientoId(), cuerpo.monto(), cuerpo.referencia(), cuerpo.motivo()));
    }

    /** Depósito confirmado por Stripe. */
    @Schema(example = "{\"depositoId\":\"6f1d2a3b-4c5d-4e6f-8a9b-0c1d2e3f4a5b\","
        + "\"usuarioId\":\"0b6e9f1c-1111-4c2a-9d7e-5b8a0c3d2e1f\",\"monto\":\"100.00\"}")
    public record AcreditacionDto(@NotNull UUID depositoId, @NotNull UUID usuarioId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal monto) {
    }

    /** Reverso pedido por ms11. */
    @Schema(example = "{\"referencia\":\"STRIPE_DISPUTA:dp_1\",\"usuarioId\":\"0b6e9f1c-1111-4c2a-9d7e-5b8a0c3d2e1f\","
        + "\"tipo\":\"DEPOSITO\",\"depositoId\":\"6f1d2a3b-4c5d-4e6f-8a9b-0c1d2e3f4a5b\",\"monto\":\"100.00\","
        + "\"motivo\":\"Contracargo del depósito\"}")
    public record ReversoDto(@NotBlank @Size(max = 120) String referencia, @NotNull UUID usuarioId,
            @NotBlank String tipo, UUID depositoId, UUID movimientoId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal monto, String motivo) {
    }
}
