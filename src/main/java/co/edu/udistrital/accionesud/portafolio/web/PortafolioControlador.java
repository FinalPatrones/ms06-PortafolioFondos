package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.servicio.PortafolioServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.PortafolioServicio.Portafolio;
import co.edu.udistrital.accionesud.portafolio.servicio.PortafolioServicio.Pyg;
import co.edu.udistrital.accionesud.portafolio.servicio.PortafolioServicio.Valorizada;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Portafolio valorizado y ganancias o pérdidas (HU-34 · RF-28 · CU-16). */
@RestController
@Tag(name = OpenApiConfig.TAG_PORTAFOLIO)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class PortafolioControlador {

    private final PortafolioServicio servicio;
    private final Clock reloj;

    public PortafolioControlador(PortafolioServicio servicio, Clock reloj) {
        this.servicio = servicio;
        this.reloj = reloj;
    }

    @Operation(summary = "Posiciones con valor actual, ganancia o pérdida y el saldo",
        description = "El precio sale de ms03 (cot:{ticker} en db04). Si ms03 no lo tiene, la posición queda "
            + "sin valorizar (precioActual nulo) y el total usa su costo.")
    @ApiResponse(responseCode = "200", description = "Portafolio")
    @GetMapping("/portafolio")
    public Portafolio portafolio(@Parameter(hidden = true) UsuarioAutenticado usuario) {
        return servicio.portafolio(usuario.id());
    }

    @Operation(summary = "Detalle de una posición")
    @ApiResponse(responseCode = "200", description = "Posición valorizada")
    @ApiResponse(responseCode = "404", description = "No tiene acciones de ese ticker")
    @GetMapping("/portafolio/posiciones/{ticker}")
    public Valorizada posicion(@Parameter(hidden = true) UsuarioAutenticado usuario, @PathVariable String ticker) {
        return servicio.posicion(usuario.id(), ticker);
    }

    @Operation(summary = "Ganancias y pérdidas del periodo [desde, hasta)",
        description = "Realizada: ventas del periodo. No realizada: posiciones abiertas hoy. Por defecto, 30 días.")
    @ApiResponse(responseCode = "200", description = "PyG")
    @ApiResponse(responseCode = "400", description = "desde es posterior a hasta")
    @GetMapping("/pyg")
    public Pyg pyg(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestParam(required = false) Instant desde, @RequestParam(required = false) Instant hasta) {
        Instant fin = hasta == null ? reloj.instant() : hasta;
        Instant inicio = desde == null ? fin.minus(Duration.ofDays(30)) : desde;
        if (inicio.isAfter(fin)) {
            throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS,
                "desde debe ser anterior a hasta");
        }
        return servicio.pyg(usuario.id(), inicio, fin);
    }
}
