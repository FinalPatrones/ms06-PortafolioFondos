package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.liquidaciones.LiquidacionesComisionistas.Liquidacion;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.ClienteComision;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.DetalleLiquidacion;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionComisionistasServicio.PendientePropio;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * El comisionista consulta sus liquidaciones (28-nov · HU-66 · RF-54 · CU-31): lo que se le
 * debe y aún no se ha pagado, los pagos registrados y las comisiones de cada uno. Solo lo
 * suyo: el usuario sale de {@code X-Usuario-Id}. inf01 ya enruta
 * {@code /api/comisionistas/me/liquidaciones} a ms06 (el resto de {@code /api/comisionistas}
 * va a ms12). No muestra quién registró el pago.
 */
@RestController
@RequestMapping("/comisionistas/me/liquidaciones")
@Tag(name = OpenApiConfig.TAG_COMISIONISTA)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class MisLiquidacionesControlador {

    private static final int TAMANO_MAXIMO = 100;

    private final LiquidacionComisionistasServicio servicio;

    public MisLiquidacionesControlador(LiquidacionComisionistasServicio servicio) {
        this.servicio = servicio;
    }

    @Operation(summary = "Lo que se me debe y aún no se ha pagado",
        description = "Comisiones cobradas hasta el día `hasta` (UTC, incluido; por defecto hoy) que ninguna "
            + "liquidación ha pagado, por cliente y por orden. Sin comisiones, total 0.")
    @ApiResponse(responseCode = "200", description = "Pendiente del comisionista")
    @ApiResponse(responseCode = "403", description = "No es COMISIONISTA")
    @GetMapping("/pendiente")
    public PendientePropio pendiente(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        exigirComisionista(usuario);
        return servicio.pendienteDe(usuario.id(), hasta);
    }

    @Operation(summary = "Mis liquidaciones (la más reciente primero)")
    @ApiResponse(responseCode = "200", description = "Página de liquidaciones")
    @ApiResponse(responseCode = "403", description = "No es COMISIONISTA")
    @GetMapping
    public Pagina historial(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "20") int tamano) {
        exigirComisionista(usuario);
        int limite = Math.max(1, Math.min(tamano, TAMANO_MAXIMO));
        int numero = Math.max(0, pagina);
        List<LiquidacionPropia> contenido = servicio.historial(usuario.id(), limite, numero * limite).stream()
            .map(LiquidacionPropia::de).toList();
        return new Pagina(contenido, numero, limite, servicio.contar(usuario.id()));
    }

    @Operation(summary = "Una de mis liquidaciones con las comisiones que pagó, por cliente y por orden")
    @ApiResponse(responseCode = "200", description = "Detalle")
    @ApiResponse(responseCode = "403", description = "No es COMISIONISTA")
    @ApiResponse(responseCode = "404", description = "No existe o es de otro comisionista")
    @GetMapping("/{id}")
    public DetallePropio detalle(@Parameter(hidden = true) UsuarioAutenticado usuario, @PathVariable UUID id) {
        exigirComisionista(usuario);
        DetalleLiquidacion d = servicio.detalleDe(id, usuario.id());
        return new DetallePropio(LiquidacionPropia.de(d.liquidacion()), d.clientes());
    }

    private static void exigirComisionista(UsuarioAutenticado usuario) {
        if (!usuario.roles().contains("COMISIONISTA")) {
            throw new OperacionRechazadaException(OperacionRechazadaException.SIN_PERMISO,
                "Solo un comisionista consulta sus liquidaciones");
        }
    }

    /** La liquidación como la ve el comisionista: sin el administrador que la registró. */
    public record LiquidacionPropia(UUID id, LocalDate periodoDesde, LocalDate periodoHasta, BigDecimal total,
            int comisiones, LocalDate fechaPago, String referencia, String notas, Instant liquidadaEn) {

        static LiquidacionPropia de(Liquidacion l) {
            return new LiquidacionPropia(l.id(), l.periodoDesde(), l.periodoHasta(), l.total(), l.comisiones(),
                l.fechaPago(), l.referencia(), l.notas(), l.liquidadaEn());
        }
    }

    public record DetallePropio(LiquidacionPropia liquidacion, List<ClienteComision> clientes) {
    }

    public record Pagina(List<LiquidacionPropia> contenido, int pagina, int tamano, long total) {
    }
}
