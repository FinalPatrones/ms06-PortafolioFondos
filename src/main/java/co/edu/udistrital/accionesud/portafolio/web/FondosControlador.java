package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.CheckoutDeposito;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    @Operation(summary = "Ya no se usa: los depósitos se pagan con Stripe (POST /fondos/depositos/checkout)")
    @ApiResponse(responseCode = "410", description = "DEPOSITO_POR_STRIPE")
    @PostMapping("/depositos")
    @ResponseStatus(HttpStatus.CREATED)
    public MovimientoDto depositar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestHeader(name = CLAVE, required = false) String clave, @RequestBody(required = false) Object cuerpo) {
        return MovimientoDto.de(fondos.depositar(usuario.id(), null, null, clave));
    }

    @Operation(summary = "Abre el pago de un depósito en Stripe Checkout",
        description = "Valida que sea un inversionista ACTIVO y los límites del custodio, y devuelve la URL de "
            + "Stripe. El saldo se acredita cuando Stripe confirma el pago (webhook en ms11).")
    @ApiResponse(responseCode = "201", description = "depositoId y url de Stripe Checkout")
    @ApiResponse(responseCode = "400", description = "Monto inválido")
    @ApiResponse(responseCode = "403", description = "No es un inversionista ACTIVO")
    @ApiResponse(responseCode = "409", description = "LIMITE_DIARIO o LIMITE_OPERACIONES del custodio")
    @ApiResponse(responseCode = "503", description = "PAGOS_NO_DISPONIBLES: ms11 o Stripe no responden")
    @PostMapping("/depositos/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckoutDeposito checkoutDeposito(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @Valid @RequestBody MontoDto cuerpo) {
        FondosOtpControlador.exigirQuePuedaMoverFondos(usuario);
        return fondos.checkoutDeposito(usuario.id(), cuerpo.monto());
    }

    @Operation(summary = "Estado de un depósito por Stripe (pantalla de regreso)",
        description = "estado de Stripe (pendiente, pagado, fallido, vencido o rechazado), motivoFallo "
            + "(card_declined, insufficient_funds…) y si ya está acreditado en el saldo.")
    @ApiResponse(responseCode = "200", description = "Estado del depósito")
    @ApiResponse(responseCode = "404", description = "No existe o es de otro usuario")
    @GetMapping("/depositos/{id}")
    public EstadoDepositoDto estadoDeposito(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @PathVariable UUID id) {
        return EstadoDepositoDto.de(fondos.estadoDeposito(usuario.id(), id));
    }

    @Operation(summary = "Cuánto de un retiro puede volver a la tarjeta",
        description = "Lo depositado por Stripe que aún no se ha devuelto. null si la pasarela no responde.")
    @ApiResponse(responseCode = "200", description = "reembolsableTarjeta en USD")
    @GetMapping("/retiros/reembolsable")
    public Map<String, BigDecimal> reembolsable(@Parameter(hidden = true) UsuarioAutenticado usuario) {
        Map<String, BigDecimal> respuesta = new HashMap<>();
        respuesta.put("reembolsableTarjeta", fondos.reembolsableTarjeta(usuario.id()));
        return respuesta;
    }

    @Operation(summary = "Retira fondos disponibles con el código de verificación (CU-22)",
        description = "Primero POST /fondos/otp con la operación RETIRO y el mismo monto. Lo depositado por Stripe "
            + "vuelve a la tarjeta (aTarjeta); el resto llega por transferencia bancaria (porTransferencia).")
    @ApiResponse(responseCode = "201", description = "Retiro registrado con su desglose")
    @ApiResponse(responseCode = "401", description = "Código incorrecto o vencido")
    @ApiResponse(responseCode = "403", description = "No es un inversionista ACTIVO")
    @ApiResponse(responseCode = "409", description = "FONDOS_INSUFICIENTES, LIMITE_* o REEMBOLSO_RECHAZADO")
    @ApiResponse(responseCode = "503", description = "PAGOS_NO_DISPONIBLES: no se descontó nada")
    @PostMapping("/retiros")
    @ResponseStatus(HttpStatus.CREATED)
    public RetiroDto retirar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestHeader(name = CLAVE, required = false) String clave, @Valid @RequestBody OperacionDto cuerpo) {
        FondosOtpControlador.exigirQuePuedaMoverFondos(usuario);
        return RetiroDto.de(fondos.retirar(usuario.id(), cuerpo.monto(), cuerpo.codigo(), clave));
    }

    /** Monto de un depósito. */
    @Schema(example = "{\"monto\":500.00}")
    public record MontoDto(
            @NotNull @DecimalMin(value = "0.50", message = "debe ser al menos USD 0.50 (mínimo de Stripe)")
            @Digits(integer = 9, fraction = 2, message = "máximo 9 enteros y 2 decimales") BigDecimal monto) {
    }

    /** Depósito por Stripe visto desde la pantalla de regreso. */
    public record EstadoDepositoDto(UUID depositoId, String estado, BigDecimal monto, String motivoFallo,
            boolean acreditado) {

        static EstadoDepositoDto de(FondosServicio.EstadoDepositoVista v) {
            return new EstadoDepositoDto(v.deposito().depositoId(), v.deposito().estado(), v.deposito().monto(),
                v.deposito().motivoFallo(), v.acreditado());
        }
    }

    /** Retiro con su desglose: a la tarjeta y por transferencia (null en un reintento). */
    public record RetiroDto(UUID id, String tipo, BigDecimal monto, Instant ocurridoEn, BigDecimal aTarjeta,
            BigDecimal porTransferencia) {

        static RetiroDto de(FondosServicio.RetiroHecho r) {
            BigDecimal transferencia = r.aTarjeta() == null ? null
                : r.movimiento().monto().abs().subtract(r.aTarjeta());
            return new RetiroDto(r.movimiento().id(), r.movimiento().tipo().name(), r.movimiento().monto(),
                r.movimiento().ocurridoEn(), r.aTarjeta(), transferencia);
        }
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
