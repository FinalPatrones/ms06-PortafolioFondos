package co.edu.udistrital.accionesud.portafolio.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Documentación OpenAPI de ms06 (convención de {@code repositorios/CLAUDE.md} §10):
 * especificación en {@code /docs/openapi.json} y Swagger UI en {@code /docs/}.
 */
@Configuration
public class OpenApiConfig implements WebMvcConfigurer {

    /** Nombre del esquema de seguridad de los endpoints con JWT (lo valida inf01). */
    public static final String JWT = "jwt";
    public static final String TAG_FONDOS = "Fondos";
    public static final String TAG_PORTAFOLIO = "Portafolio";
    public static final String TAG_ADMIN = "Administración";
    public static final String TAG_COMISIONISTA = "Comisionista";
    public static final String TAG_INTERNO = "Interno (red backend)";

    @Bean
    OpenAPI documentacionMs06() {
        return new OpenAPI()
            .info(new Info()
                .title("ms06 · Portafolio y Fondos")
                .version("v1")
                .description("""
                    Libro contable del usuario: saldo, movimientos, depósitos y retiros con código de \
                    verificación, portafolio y comisiones de Acciones UD. Errores en RFC 9457 \
                    (application/problem+json); los 400 traen `errores` por campo y los 429 la cabecera \
                    Retry-After. Contrato completo: contratos.md del repositorio."""))
            .servers(List.of(
                new Server().url("/api").description("Público, a través de inf01 (/api/<ruta>)"),
                new Server().url("/").description("Directo al servicio (red backend o local)")))
            .components(new Components().addSecuritySchemes(JWT, new SecurityScheme()
                .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                .description("Access token de ms01. inf01 lo valida y reenvía X-Usuario-Id, X-Usuario-Roles y "
                    + "X-Usuario-Estado.")))
            .tags(List.of(
                new Tag().name(TAG_FONDOS).description(
                    "Saldo, movimientos, depósitos y retiros con código de verificación (HU-33, HU-35)"),
                new Tag().name(TAG_PORTAFOLIO).description("Posiciones valorizadas y ganancias o pérdidas (HU-34)"),
                new Tag().name(TAG_ADMIN).description(
                    "Parámetros de comisión (HU-36) y liquidación de comisionistas (HU-66). Solo ADMINISTRADOR."),
                new Tag().name(TAG_COMISIONISTA).description(
                    "Liquidaciones del propio comisionista: lo pendiente y lo pagado (HU-66). Solo COMISIONISTA."),
                new Tag().name(TAG_INTERNO).description(
                    "Saga de ms04 (validar, comisión, reservas). Solo existe en la red backend: inf01 responde 404 "
                        + "a /interno/. No lleva JWT.")));
    }

    /** {@code /docs} y {@code /docs/} llevan a la UI (con el prefijo de inf01 si lo hay). */
    @Override
    public void addViewControllers(ViewControllerRegistry registro) {
        registro.addRedirectViewController("/docs", "/docs/index.html");
        registro.addRedirectViewController("/docs/", "/docs/index.html");
    }
}
