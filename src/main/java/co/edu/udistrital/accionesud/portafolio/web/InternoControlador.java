package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.Lado;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.servicio.ComisionesServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.ReservasServicio.SolicitudReserva;
import co.edu.udistrital.accionesud.portafolio.servicio.ReservasServicio.Validacion;
import co.edu.udistrital.accionesud.portafolio.servicio.ReservasServicio;
import co.edu.udistrital.accionesud.portafolio.web.Respuestas.ReservaDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints síncronos de la saga de ms04 (S4-05, S4-06, S4-09). Solo red backend. */
@RestController
@RequestMapping("/interno")
@Tag(name = OpenApiConfig.TAG_INTERNO)
public class InternoControlador {

    private final ComisionesServicio comisiones;
    private final ReservasServicio reservas;

    public InternoControlador(ComisionesServicio comisiones, ReservasServicio reservas) {
        this.comisiones = comisiones;
        this.reservas = reservas;
    }

    @Operation(summary = "Comisión de una orden (previsualización)",
        description = "Porcentaje vigente del mercado sobre la base, a 2 decimales; con comisionista, 60/40.")
    @ApiResponse(responseCode = "200", description = "Desglose de la comisión")
    @PostMapping("/comisiones/calcular")
    public ComisionCobrada calcular(@Valid @RequestBody CalculoDto cuerpo) {
        return comisiones.calcular(cuerpo.mercadoCodigo(), cuerpo.base(), cuerpo.comisionistaId());
    }

    @Operation(summary = "Comisión cobrada por orden (ms12, escenario 6)",
        description = "Suma de las comisiones de las ejecuciones de cada orden: valor operado (base), porcentaje, "
            + "total y reparto entre Acciones UD y el comisionista. Las órdenes sin ejecutar no aparecen. "
            + "Hasta 200 ids separados por comas.")
    @ApiResponse(responseCode = "200", description = "Comisiones por orden")
    @GetMapping("/comisiones/ordenes")
    public List<LibroContable.ComisionOrden> comisionesDeOrdenes(@RequestParam("ids") List<UUID> ids) {
        return comisiones.deOrdenes(ids);
    }

    @Operation(summary = "Valida fondos (compra) o acciones (venta) sin reservar")
    @ApiResponse(responseCode = "200", description = "suficiente, disponible y requerido")
    @PostMapping("/fondos/validar")
    public Validacion validar(@Valid @RequestBody ValidacionDto cuerpo) {
        return reservas.validar(cuerpo.usuarioId(), cuerpo.lado(), cuerpo.ticker(), cuerpo.cantidad(),
            cuerpo.monto() == null ? BigDecimal.ZERO : cuerpo.monto());
    }

    @Operation(summary = "Reserva fondos o acciones para una orden (idempotente por ordenId)")
    @ApiResponse(responseCode = "201", description = "Reserva ACTIVA (o la ya existente de la orden)")
    @ApiResponse(responseCode = "409", description = "FONDOS_INSUFICIENTES o ACCIONES_INSUFICIENTES")
    @PostMapping("/reservas")
    @ResponseStatus(HttpStatus.CREATED)
    public ReservaDto reservar(@Valid @RequestBody ReservaSolicitudDto cuerpo) {
        if (cuerpo.lado() == Lado.COMPRA && cuerpo.monto() == null) {
            throw new OperacionRechazadaException(
                OperacionRechazadaException.DATOS_INVALIDOS,
                "Una compra necesita el monto a reservar");
        }
        return ReservaDto.de(reservas.reservar(new SolicitudReserva(cuerpo.ordenId(), cuerpo.usuarioId(),
            cuerpo.lado(), cuerpo.ticker(), cuerpo.mercadoCodigo(), cuerpo.cantidad(), cuerpo.monto())));
    }

    @Operation(summary = "Libera lo que quede de una reserva (compensación)")
    @ApiResponse(responseCode = "200", description = "Reserva cerrada (LIBERADA o CONSUMIDA)")
    @ApiResponse(responseCode = "404", description = "La reserva no existe")
    @DeleteMapping("/reservas/{id}")
    public ReservaDto liberar(@PathVariable UUID id) {
        return ReservaDto.de(reservas.liberar(id));
    }

    /** Base de la comisión: precio × cantidad. */
    @Schema(example = "{\"mercadoCodigo\":\"NASDAQ\",\"base\":2284.10}")
    public record CalculoDto(String mercadoCodigo,
            @NotNull @DecimalMin("0") BigDecimal base, UUID comisionistaId) {
    }

    /** Validación previa de ms04. */
    @Schema(example = "{\"usuarioId\":\"0b6e9f1c-1111-4c2a-9d7e-5b8a0c3d2e1f\",\"lado\":\"COMPRA\","
        + "\"ticker\":\"AAPL\",\"cantidad\":10,\"monto\":2329.78}")
    public record ValidacionDto(@NotNull UUID usuarioId, @NotNull Lado lado, @NotBlank String ticker,
            @NotNull @DecimalMin("0.000001") BigDecimal cantidad, BigDecimal monto) {
    }

    /** Reserva pedida por la saga. */
    @Schema(example = "{\"ordenId\":\"c3a1e7d2-2222-4f0b-8c1a-7e6d5c4b3a29\","
        + "\"usuarioId\":\"0b6e9f1c-1111-4c2a-9d7e-5b8a0c3d2e1f\",\"lado\":\"COMPRA\",\"ticker\":\"AAPL\","
        + "\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":10,\"monto\":2329.78}")
    public record ReservaSolicitudDto(@NotNull UUID ordenId, @NotNull UUID usuarioId, @NotNull Lado lado,
            @NotBlank String ticker, @NotBlank String mercadoCodigo,
            @NotNull @DecimalMin("0.000001") BigDecimal cantidad, @DecimalMin("0.01") BigDecimal monto) {
    }
}
