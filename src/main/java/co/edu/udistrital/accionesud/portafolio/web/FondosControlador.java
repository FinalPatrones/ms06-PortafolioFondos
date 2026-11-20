package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.servicio.FondosServicio;
import co.edu.udistrital.accionesud.portafolio.web.Respuestas.DetalleMovimientoDto;
import co.edu.udistrital.accionesud.portafolio.web.Respuestas.MovimientoDto;
import co.edu.udistrital.accionesud.portafolio.web.Respuestas.SaldoDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Saldo, movimientos, depósitos y retiros del usuario autenticado (HU-33 · HU-35 · CU-22). */
@RestController
@RequestMapping("/fondos")
@Tag(name = OpenApiConfig.TAG_FONDOS)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class FondosControlador {

    private static final String CLAVE = "Idempotency-Key";

    private final FondosServicio fondos;

    public FondosControlador(FondosServicio fondos) {
        this.fondos = fondos;
    }

    @Operation(summary = "Saldo disponible, reservado y total")
    @ApiResponse(responseCode = "200", description = "Saldo en USD; en cero si nunca ha operado")
    @GetMapping("/saldo")
    public SaldoDto saldo(@Parameter(hidden = true) UsuarioAutenticado usuario) {
        return SaldoDto.de(fondos.saldo(usuario.id()));
    }

    @Operation(summary = "Libro de movimientos, del más reciente al más viejo",
        description = "Filtros opcionales por tipo, ticker (desglose de compras de una posición) y rango de fechas "
            + "[desde, hasta). Página desde 0, máximo 100.")
    @ApiResponse(responseCode = "200", description = "Movimientos")
    @GetMapping("/movimientos")
    public List<MovimientoDto> movimientos(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) TipoMovimiento tipo, @RequestParam(required = false) String ticker,
            @RequestParam(required = false) Instant desde,
            @RequestParam(required = false) Instant hasta, @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamano) {
        return fondos.movimientos(usuario.id(), tipo, ticker, desde, hasta, pagina, tamano).stream()
            .map(MovimientoDto::de).toList();
    }

    @Operation(summary = "Desglose de un movimiento: valor, comisión de Acciones UD y del comisionista")
    @ApiResponse(responseCode = "200", description = "Movimiento con su comisión y, en ventas, la ganancia realizada")
    @ApiResponse(responseCode = "404", description = "No existe o es de otro usuario (codigo NO_ENCONTRADO)")
    @GetMapping("/movimientos/{id}")
    public DetalleMovimientoDto detalle(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @PathVariable UUID id) {
        return DetalleMovimientoDto.de(fondos.detalle(usuario.id(), id));
    }

    @Operation(summary = "Deposita fondos con el código de verificación (CU-22)",
        description = "Primero POST /fondos/otp con la operación DEPOSITO y el mismo monto. Con la cabecera "
            + "Idempotency-Key un reintento devuelve el mismo movimiento sin pedir otro código.")
    @ApiResponse(responseCode = "201", description = "Depósito registrado")
    @ApiResponse(responseCode = "400", description = "Monto o código inválidos")
    @ApiResponse(responseCode = "401", description = "Código incorrecto (intentosRestantes) o vencido")
    @ApiResponse(responseCode = "403", description = "No es un inversionista ACTIVO")
    @ApiResponse(responseCode = "429", description = "Intentos agotados")
    @ApiResponse(responseCode = "503", description = "ms01 no pudo validar el código")
    @PostMapping("/depositos")
    @ResponseStatus(HttpStatus.CREATED)
    public MovimientoDto depositar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestHeader(name = CLAVE, required = false) String clave, @Valid @RequestBody OperacionDto cuerpo) {
        FondosOtpControlador.exigirQuePuedaMoverFondos(usuario);
        return MovimientoDto.de(fondos.depositar(usuario.id(), cuerpo.monto(), cuerpo.codigo(), clave));
    }

    @Operation(summary = "Retira fondos disponibles con el código de verificación (CU-22)",
        description = "Primero POST /fondos/otp con la operación RETIRO y el mismo monto.")
    @ApiResponse(responseCode = "201", description = "Retiro registrado")
    @ApiResponse(responseCode = "401", description = "Código incorrecto o vencido")
    @ApiResponse(responseCode = "403", description = "No es un inversionista ACTIVO")
    @ApiResponse(responseCode = "409", description = "Saldo disponible insuficiente (FONDOS_INSUFICIENTES)")
    @PostMapping("/retiros")
    @ResponseStatus(HttpStatus.CREATED)
    public MovimientoDto retirar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestHeader(name = CLAVE, required = false) String clave, @Valid @RequestBody OperacionDto cuerpo) {
        FondosOtpControlador.exigirQuePuedaMoverFondos(usuario);
        return MovimientoDto.de(fondos.retirar(usuario.id(), cuerpo.monto(), cuerpo.codigo(), clave));
    }

    /** Cuerpo de depósitos y retiros. */
    @Schema(example = "{\"monto\":500.00,\"codigo\":\"123456\"}")
    public record OperacionDto(
            @NotNull @DecimalMin(value = "0.01", message = "debe ser mayor que cero")
            @Digits(integer = 9, fraction = 2, message = "máximo 9 enteros y 2 decimales") BigDecimal monto,
            @NotBlank @Pattern(regexp = "^\\d{6}$", message = "debe tener 6 dígitos") String codigo) {

        /** Sin el código, por si el DTO llega a un log. */
        @Override
        public String toString() {
            return "OperacionDto[monto=" + monto + "]";
        }
    }
}
