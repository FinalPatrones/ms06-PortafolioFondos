package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.liquidaciones.LiquidacionesComisionistas.Liquidacion;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.CierrePeriodo;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.DetalleLiquidacion;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.Registro;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liquidación de comisionistas (27-nov · HU-66 · RF-54 · CU-31). Solo ADMINISTRADOR. Va bajo
 * {@code /admin/comisiones} para usar la ruta de inf01 que ya llega a ms06.
 */
@RestController
@RequestMapping("/admin/comisiones/liquidaciones")
@Tag(name = OpenApiConfig.TAG_ADMIN)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class LiquidacionesControlador {

    private static final int TAMANO_MAXIMO = 100;

    private final LiquidacionComisionistasServicio servicio;

    public LiquidacionesControlador(LiquidacionComisionistasServicio servicio) {
        this.servicio = servicio;
    }

    @Operation(summary = "Cierre de periodo: comisiones por pagar a cada comisionista",
        description = "Lo pendiente hasta el día `hasta` (UTC, incluido; por defecto hoy), con el detalle por "
            + "cliente y por orden. Solo cuenta la parte del comisionista de cada comisión.")
    @ApiResponse(responseCode = "200", description = "Pendientes por comisionista, el mayor primero")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @GetMapping("/pendientes")
    public CierrePeriodo pendientes(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        exigirAdministrador(usuario);
        return servicio.pendientes(hasta);
    }

    @Operation(summary = "Registra el pago de lo pendiente de un comisionista hasta una fecha",
        description = "Marca sus comisiones como liquidadas; es definitivo. Si `totalEsperado` no coincide con "
            + "lo pendiente, no registra nada.")
    @ApiResponse(responseCode = "201", description = "Liquidación con su detalle")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @ApiResponse(responseCode = "409", description = "SIN_COMISIONES_PENDIENTES, TOTAL_DESACTUALIZADO o "
        + "REFERENCIA_REPETIDA")
    @ApiResponse(responseCode = "422", description = "DATOS_INVALIDOS")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DetalleLiquidacion registrar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestBody RegistroDto registro) {
        exigirAdministrador(usuario);
        return servicio.registrar(new Registro(registro.comisionistaId(), registro.hasta(), registro.fechaPago(),
            registro.referencia(), registro.notas(), registro.totalEsperado()), usuario.id());
    }

    @Operation(summary = "Liquidaciones registradas (la más reciente primero)")
    @ApiResponse(responseCode = "200", description = "Página de liquidaciones")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @GetMapping
    public Pagina historial(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) UUID comisionista,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "20") int tamano) {
        exigirAdministrador(usuario);
        int limite = Math.max(1, Math.min(tamano, TAMANO_MAXIMO));
        int numero = Math.max(0, pagina);
        return new Pagina(servicio.historial(comisionista, limite, numero * limite), numero, limite,
            servicio.contar(comisionista));
    }

    @Operation(summary = "Una liquidación con las comisiones que pagó, por cliente y por orden")
    @ApiResponse(responseCode = "200", description = "Detalle")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @ApiResponse(responseCode = "404", description = "No existe")
    @GetMapping("/{id}")
    public DetalleLiquidacion detalle(@Parameter(hidden = true) UsuarioAutenticado usuario, @PathVariable UUID id) {
        exigirAdministrador(usuario);
        return servicio.detalle(id);
    }

    private static void exigirAdministrador(UsuarioAutenticado usuario) {
        if (!usuario.roles().contains("ADMINISTRADOR")) {
            throw new OperacionRechazadaException(OperacionRechazadaException.SIN_PERMISO,
                "Solo un administrador liquida comisionistas");
        }
    }

    @Schema(example = "{\"comisionistaId\":\"5b0c3f8e-1d2a-4c55-9a77-2f4e8d1b6c90\",\"hasta\":\"2026-11-30\","
        + "\"fechaPago\":\"2026-12-01\",\"referencia\":\"TRF-2026-11-0042\",\"notas\":\"Pago de noviembre\","
        + "\"totalEsperado\":152.40}")
    public record RegistroDto(UUID comisionistaId, LocalDate hasta, LocalDate fechaPago, String referencia,
            String notas, BigDecimal totalEsperado) {
    }

    public record Pagina(List<Liquidacion> contenido, int pagina, int tamano, long total) {
    }
}
