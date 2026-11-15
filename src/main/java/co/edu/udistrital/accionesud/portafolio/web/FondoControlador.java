package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.fondo.FondoAccionesUd;
import co.edu.udistrital.accionesud.portafolio.fondo.FondoAccionesUd.MovimientoFondo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fondo de Acciones UD (15-nov): saldo, totales y libro de movimientos de la cuenta de la
 * plataforma. Lo ven el ADMINISTRADOR y la JUNTA_DIRECTIVA. Va bajo
 * {@code /admin/comisiones} para usar la ruta de inf01 que ya existe.
 */
@RestController
@RequestMapping("/admin/comisiones/fondo")
@Tag(name = OpenApiConfig.TAG_ADMIN)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class FondoControlador {

    static final Set<String> ROLES = Set.of("ADMINISTRADOR", "JUNTA_DIRECTIVA");
    private static final int TAMANO_MAXIMO = 200;

    private final FondoAccionesUd fondo;

    public FondoControlador(FondoAccionesUd fondo) {
        this.fondo = fondo;
    }

    @Operation(summary = "Saldo del fondo, totales y entradas por mes del periodo",
        description = "Periodo [desde, hasta] en fechas UTC; sin fechas, desde el inicio hasta hoy. "
            + "`consistente` dice si el libro cuadra (secuencia sin huecos y saldos encadenados).")
    @ApiResponse(responseCode = "200", description = "Resumen")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR ni JUNTA_DIRECTIVA")
    @GetMapping
    public Resumen resumen(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        exigirRol(usuario);
        Periodo p = Periodo.de(desde, hasta);
        FondoAccionesUd.Cuenta cuenta = fondo.cuenta();
        List<String> problemas = fondo.verificar();
        return new Resumen(cuenta.saldo(), cuenta.movimientos(), fondo.totales(p.desde(), p.hasta()),
            fondo.porMes(p.desde(), p.hasta()), problemas.isEmpty(), problemas);
    }

    @Operation(summary = "Movimientos del fondo (más reciente primero)",
        description = "Cada uno con su saldo, la comisión de la que sale y su origen (orden, usuario, comisionista).")
    @ApiResponse(responseCode = "200", description = "Página de movimientos")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR ni JUNTA_DIRECTIVA")
    @GetMapping("/movimientos")
    public Pagina movimientos(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) UUID comisionista,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "50") int tamano) {
        exigirRol(usuario);
        Periodo p = Periodo.de(desde, hasta);
        int limite = Math.max(1, Math.min(tamano, TAMANO_MAXIMO));
        int numero = Math.max(0, pagina);
        return new Pagina(fondo.movimientos(p.desde(), p.hasta(), comisionista, limite, numero * limite),
            numero, limite, fondo.contar(p.desde(), p.hasta(), comisionista));
    }

    @Operation(summary = "Movimientos del fondo en CSV (para auditoría y la junta)")
    @ApiResponse(responseCode = "200", description = "text/csv")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR ni JUNTA_DIRECTIVA")
    @GetMapping(value = "/movimientos.csv", produces = "text/csv")
    public ResponseEntity<String> csv(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        exigirRol(usuario);
        Periodo p = Periodo.de(desde, hasta);
        String filas = fondo.movimientos(p.desde(), p.hasta(), null, Integer.MAX_VALUE, 0).stream()
            .map(FondoControlador::fila).collect(Collectors.joining("\n"));
        String cuerpo = "secuencia,ocurrido_en,tipo,monto,saldo,base,porcentaje,comision_total,parte_comisionista,"
            + "tipo_movimiento,ticker,orden_id,usuario_id,comisionista_id,movimiento_id\n" + filas + "\n";
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"fondo-acciones-ud.csv\"")
            .contentType(new MediaType("text", "csv")).body(cuerpo);
    }

    private static String fila(MovimientoFondo m) {
        return String.join(",", String.valueOf(m.secuencia()), m.ocurridoEn().toString(), m.tipo(),
            m.monto().toPlainString(), m.saldo().toPlainString(), m.base().toPlainString(),
            m.porcentaje().toPlainString(), m.comisionTotal().toPlainString(), m.parteComisionista().toPlainString(),
            m.tipoMovimiento(), texto(m.ticker()), texto(m.ordenId()), texto(m.usuarioId()),
            texto(m.comisionistaId()), texto(m.movimientoId()));
    }

    private static String texto(Object valor) {
        return valor == null ? "" : valor.toString();
    }

    static void exigirRol(UsuarioAutenticado usuario) {
        if (usuario.roles().stream().noneMatch(ROLES::contains)) {
            throw new OperacionRechazadaException(OperacionRechazadaException.SIN_PERMISO,
                "Solo el administrador o la junta directiva ven el fondo de Acciones UD");
        }
    }

    /** [desde 00:00 UTC, hasta + 1 día 00:00 UTC). */
    record Periodo(Instant desde, Instant hasta) {
        static Periodo de(LocalDate desde, LocalDate hasta) {
            Instant inicio = desde == null ? Instant.EPOCH : desde.atStartOfDay(ZoneOffset.UTC).toInstant();
            Instant fin = (hasta == null ? LocalDate.now(ZoneOffset.UTC) : hasta).plusDays(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant();
            return new Periodo(inicio, fin);
        }
    }

    public record Resumen(BigDecimal saldo, long movimientosTotales, FondoAccionesUd.Totales periodo,
            List<FondoAccionesUd.PorMes> porMes, boolean consistente, List<String> problemas) {
    }

    public record Pagina(List<MovimientoFondo> contenido, int pagina, int tamano, long total) {
    }
}
