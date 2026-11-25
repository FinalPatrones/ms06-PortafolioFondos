package co.edu.udistrital.accionesud.portafolio.fondo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Fondo de Acciones UD sobre PostgreSQL real: lo que entra con cada liquidación y su libro. */
@SpringBootTest
@AutoConfigureMockMvc
class FondoIntegracionTest extends PruebaConPostgres {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LiquidacionServicio liquidacion;

    @Autowired
    private FondoAccionesUd fondo;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @MockitoBean
    private SegundoFactor segundoFactor;

    @MockitoBean
    private Precios precios;

    private static MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder p, UUID id, String roles) {
        return p.header(UsuarioAutenticado.CABECERA_ID, id.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, roles)
            .header(UsuarioAutenticado.CABECERA_ESTADO, "ACTIVO");
    }

    /** Deposita, reserva y liquida una compra de 10 acciones a 100 (base USD 1.000). */
    private UUID comprar(UUID comisionista) throws Exception {
        UUID usuario = UUID.randomUUID();
        UUID orden = UUID.randomUUID();
        mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON)
                .content("{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"monto\":5000}"))
            .andExpect(status().isCreated());
        String cuerpo = "{\"ordenId\":\"" + orden + "\",\"usuarioId\":\"" + usuario
            + "\",\"lado\":\"COMPRA\",\"ticker\":\"AAPL\",\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":10,\"monto\":1100}";
        String respuesta = mvc.perform(post("/interno/reservas").contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", UUID.randomUUID().toString());
        e.put("tipo", "OrdenEjecutada");
        e.put("version", 1);
        e.put("productor", "ms05");
        e.put("ocurridoEn", "2026-11-15T14:31:02Z");
        e.put("ordenId", orden.toString());
        e.put("usuarioId", usuario.toString());
        e.put("reservaId", json.readTree(respuesta).path("reservaId").stringValue());
        e.put("mercadoCodigo", "NASDAQ");
        e.put("lado", "COMPRA");
        e.put("ticker", "AAPL");
        e.put("cantidadEjecutada", "10");
        e.put("precioEjecucion", "100");
        e.put("cantidadPendiente", "0");
        e.put("ejecucionId", UUID.randomUUID().toString());
        if (comisionista != null) {
            e.put("comisionistaId", comisionista.toString());
        }
        liquidacion.procesar(EventoRecibido.de(json.valueToTree(e)));
        return orden;
    }

    private FondoAccionesUd.MovimientoFondo deLaOrden(UUID orden) {
        return fondo.movimientos(java.time.Instant.EPOCH, java.time.Instant.now().plusSeconds(86_400), null, 500, 0)
            .stream().filter(m -> orden.equals(m.ordenId())).findFirst().orElseThrow();
    }

    @Test
    void sinComisionistaEntraTodaLaComisionYConComisionistaSoloLaParteDeAccionesUd() throws Exception {
        BigDecimal antes = fondo.cuenta().saldo();

        UUID sola = comprar(null);
        FondoAccionesUd.MovimientoFondo m1 = deLaOrden(sola);
        assertThat(m1.comisionTotal()).isEqualByComparingTo("20.00");
        assertThat(m1.monto()).isEqualByComparingTo("20.00");
        assertThat(m1.parteComisionista()).isEqualByComparingTo("0");
        assertThat(m1.saldo()).isEqualByComparingTo(antes.add(new BigDecimal("20.00")));

        UUID comisionista = UUID.randomUUID();
        UUID asesorada = comprar(comisionista);
        FondoAccionesUd.MovimientoFondo m2 = deLaOrden(asesorada);
        assertThat(m2.monto()).isEqualByComparingTo("12.00");
        assertThat(m2.parteComisionista()).isEqualByComparingTo("8.00");
        assertThat(m2.comisionistaId()).isEqualTo(comisionista);
        assertThat(m2.secuencia()).isEqualTo(m1.secuencia() + 1);
        assertThat(m2.saldo()).isEqualByComparingTo(m1.saldo().add(new BigDecimal("12.00")));
        assertThat(fondo.cuenta().saldo()).isEqualByComparingTo(m2.saldo());
        assertThat(fondo.verificar()).isEmpty();
    }

    @Test
    void elLibroDelFondoEsAppendOnly() throws Exception {
        UUID orden = comprar(null);
        UUID id = deLaOrden(orden).id();
        assertThatThrownBy(() -> jdbc.sql("UPDATE fondo_movimiento SET monto = 0 WHERE id = :id").param("id", id)
            .update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM fondo_movimiento WHERE id = :id").param("id", id).update())
            .hasMessageContaining("append-only");
    }

    @Test
    void loVenElAdministradorYLaJuntaConResumenMovimientosYCsv() throws Exception {
        UUID comisionista = UUID.randomUUID();
        UUID orden = comprar(comisionista);
        UUID admin = UUID.randomUUID();

        mvc.perform(como(get("/admin/comisiones/fondo"), admin, "JUNTA_DIRECTIVA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.saldo").isNumber())
            .andExpect(jsonPath("$.consistente").value(true))
            .andExpect(jsonPath("$.porMes[0].mes").isString());
        mvc.perform(como(get("/admin/comisiones/fondo/movimientos"), admin, "ADMINISTRADOR")
                .param("comisionista", comisionista.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.contenido[0].ordenId").value(orden.toString()))
            .andExpect(jsonPath("$.contenido[0].monto").value(12.00));
        mvc.perform(como(get("/admin/comisiones/fondo/movimientos.csv"), admin, "ADMINISTRADOR"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Disposition", Matchers.containsString("fondo-acciones-ud.csv")))
            .andExpect(content().string(Matchers.containsString(orden.toString())));
        mvc.perform(como(get("/admin/comisiones/fondo"), admin, "INVERSIONISTA")).andExpect(status().isForbidden());
        mvc.perform(como(get("/admin/comisiones/fondo"), admin, "COMISIONISTA").param("desde", "2026-01-01")
                .param("hasta", "2026-12-31"))
            .andExpect(status().isForbidden());
    }
}
