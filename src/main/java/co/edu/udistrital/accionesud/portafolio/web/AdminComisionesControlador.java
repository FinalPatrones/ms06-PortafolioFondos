package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.servicio.ComisionesServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.ComisionesServicio.Parametros;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Parámetros de comisión con vigencia (S4-03 · HU-36). Solo ADMINISTRADOR. */
@RestController
@RequestMapping("/admin/comisiones/parametros")
@Tag(name = OpenApiConfig.TAG_ADMIN)
@SecurityRequirement(name = OpenApiConfig.JWT)
public class AdminComisionesControlador {

    private final ComisionesServicio comisiones;

    public AdminComisionesControlador(ComisionesServicio comisiones) {
        this.comisiones = comisiones;
    }

    @Operation(summary = "Porcentajes vigentes por mercado ('*' = por defecto) y división con comisionista")
    @ApiResponse(responseCode = "200", description = "Parámetros vigentes")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @GetMapping
    public Parametros consultar(@Parameter(hidden = true) UsuarioAutenticado usuario) {
        exigirAdministrador(usuario);
        return comisiones.parametros();
    }

    @Operation(summary = "Cambia el porcentaje de un mercado o la división; rige desde ahora")
    @ApiResponse(responseCode = "200", description = "Parámetros vigentes tras el cambio")
    @ApiResponse(responseCode = "403", description = "No es ADMINISTRADOR")
    @ApiResponse(responseCode = "422", description = "Porcentaje fuera de rango (DATOS_INVALIDOS)")
    @PutMapping
    public Parametros actualizar(@Parameter(hidden = true) UsuarioAutenticado usuario,
            @RequestBody CambioDto cambio) {
        exigirAdministrador(usuario);
        return comisiones.actualizar(cambio.mercadoCodigo(), cambio.porcentaje(), cambio.pctAccionesUd());
    }

    private static void exigirAdministrador(UsuarioAutenticado usuario) {
        if (!usuario.roles().contains("ADMINISTRADOR")) {
            throw new OperacionRechazadaException(OperacionRechazadaException.SIN_PERMISO,
                "Solo un administrador puede ver o cambiar las comisiones");
        }
    }

    /** Campos nulos no cambian. */
    @Schema(example = "{\"mercadoCodigo\":\"NYSE\",\"porcentaje\":1.50,\"pctAccionesUd\":60}")
    public record CambioDto(String mercadoCodigo, BigDecimal porcentaje, BigDecimal pctAccionesUd) {
    }
}
