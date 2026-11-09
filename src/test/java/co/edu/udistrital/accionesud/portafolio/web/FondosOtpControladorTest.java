package co.edu.udistrital.accionesud.portafolio.web;

import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.config.OpenApiConfig;
import co.edu.udistrital.accionesud.portafolio.otp.DesafioOtp;
import co.edu.udistrital.accionesud.portafolio.otp.IdentidadNoDisponibleException;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.OtpRechazadoException;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.servicio.FondosServicio;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest({FondosOtpControlador.class, ManejadorErrores.class})
@Import({ResolutorUsuario.class, OpenApiConfig.class})
class FondosOtpControladorTest {

    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String RETIRO = "{\"operacion\":\"RETIRO\",\"monto\":150.5}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private FondosServicio fondos;

    @MockitoBean
    private SegundoFactor segundoFactor;

    private static MockHttpServletRequestBuilder pedir(String cuerpo, String roles, String estado) {
        return post("/fondos/otp").contentType(MediaType.APPLICATION_JSON).content(cuerpo)
            .header(UsuarioAutenticado.CABECERA_ID, ID.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, roles)
            .header(UsuarioAutenticado.CABECERA_ESTADO, estado);
    }

    private static MockHttpServletRequestBuilder pedir(String cuerpo) {
        return pedir(cuerpo, "INVERSIONISTA", "ACTIVO");
    }

    @Test
    void unInversionistaActivoRecibeElDesafio() throws Exception {
        when(segundoFactor.solicitar(ID, OperacionFondos.RETIRO, new BigDecimal("150.5")))
            .thenReturn(new DesafioOtp("correo", "an***@ejemplo.com", 300));

        mvc.perform(pedir(RETIRO))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.canal").value("correo"))
            .andExpect(jsonPath("$.destino").value("an***@ejemplo.com"))
            .andExpect(jsonPath("$.expiraEn").value(300));
    }

    @Test
    void sinLasCabecerasDeInf01Es401() throws Exception {
        mvc.perform(post("/fondos/otp").contentType(MediaType.APPLICATION_JSON).content(RETIRO))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/fondos/otp").contentType(MediaType.APPLICATION_JSON).content(RETIRO)
                .header(UsuarioAutenticado.CABECERA_ID, "no-es-uuid"))
            .andExpect(status().isUnauthorized());
        verify(segundoFactor, never()).solicitar(any(), any(), any());
    }

    @Test
    void unRestringidoOUnInternoNoMuevenFondos() throws Exception {
        mvc.perform(pedir(RETIRO, "INVERSIONISTA", "OPERACIONES_RESTRINGIDAS")).andExpect(status().isForbidden());
        mvc.perform(pedir(RETIRO, "ADMINISTRADOR", "ACTIVO")).andExpect(status().isForbidden());
        mvc.perform(post("/fondos/otp").contentType(MediaType.APPLICATION_JSON).content(RETIRO)
                .header(UsuarioAutenticado.CABECERA_ID, ID.toString()))
            .andExpect(status().isForbidden());
        verify(segundoFactor, never()).solicitar(any(), any(), any());
    }

    @Test
    void validaLaOperacionYElMonto() throws Exception {
        mvc.perform(pedir("{\"operacion\":\"RETIRO\",\"monto\":0}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errores", hasKey("monto")));
        mvc.perform(pedir("{\"operacion\":\"RETIRO\",\"monto\":1.005}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errores", hasKey("monto")));
        mvc.perform(pedir("{\"monto\":10}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errores", hasKey("operacion")));
        mvc.perform(pedir("{\"operacion\":\"COMPRA\",\"monto\":10}")).andExpect(status().isBadRequest());
        verify(segundoFactor, never()).solicitar(any(), any(), any());
    }

    @Test
    void losRechazosDeMs01LleganConSusDatos() throws Exception {
        when(segundoFactor.solicitar(ID, OperacionFondos.RETIRO, new BigDecimal("150.5")))
            .thenThrow(new OtpRechazadoException(HttpStatus.TOO_MANY_REQUESTS, "Espere antes de pedir otro código",
                null, Duration.ofMillis(300)))
            .thenThrow(new OtpRechazadoException(HttpStatus.UNAUTHORIZED, "Código incorrecto", 2, null))
            .thenThrow(new IdentidadNoDisponibleException("No se pudo validar el código de verificación",
                new IllegalStateException("caído")))
            .thenThrow(new IdentidadNoDisponibleException("No se pudo validar el código de verificación", null));

        mvc.perform(pedir(RETIRO))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().string("Retry-After", "1"))
            .andExpect(jsonPath("$.reintentarEn").value(1))
            .andExpect(jsonPath("$", not(hasKey("intentosRestantes"))));
        mvc.perform(pedir(RETIRO))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.intentosRestantes").value(2))
            .andExpect(header().doesNotExist("Retry-After"));
        mvc.perform(pedir(RETIRO)).andExpect(status().isServiceUnavailable());
        mvc.perform(pedir(RETIRO)).andExpect(status().isServiceUnavailable());
    }

    @Test
    void unCuerpoQueNoEsJsonEs400() throws Exception {
        mvc.perform(pedir("{no")).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").value("El cuerpo no es un JSON válido"));
    }

    @Test
    void laDocumentacionSeRedirigeALaUi() throws Exception {
        mvc.perform(get("/docs")).andExpect(status().is3xxRedirection());
    }
}
