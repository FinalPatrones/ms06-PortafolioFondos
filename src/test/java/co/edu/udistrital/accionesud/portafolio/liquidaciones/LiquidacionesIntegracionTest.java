package co.edu.udistrital.accionesud.portafolio.liquidaciones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Liquidación de comisionistas (HU-66) sobre PostgreSQL real: cierre, pago y su historial. */
@SpringBootTest
@AutoConfigureMockMvc
class LiquidacionesIntegracionTest extends PruebaConPostgres {

    private static final String RUTA = "/admin/comisiones/liquidaciones";
    private static final String MIAS = "/comisionistas/me/liquidaciones";
    /** El movimiento lleva la hora de ms06 al liquidar, no la del evento: el cierre va hasta hoy. */
    private static final String HASTA = LocalDate.now(ZoneOffset.UTC).toString();
    private static final String AYER = LocalDate.now(ZoneOffset.UTC).minusDays(1).toString();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LiquidacionServicio liquidacion;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @MockitoBean
    private SegundoFactor segundoFactor;

    @MockitoBean
    private Precios precios;

    private final UUID admin = UUID.randomUUID();

    /** El custodio admite un depósito por usuario y día. */
    private final Set<UUID> conSaldo = new HashSet<>();

    private static MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder p, UUID id, String roles) {
        return p.header(UsuarioAutenticado.CABECERA_ID, id.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, roles)
            .header(UsuarioAutenticado.CABECERA_ESTADO, "ACTIVO");
    }

    private MockHttpServletRequestBuilder comoAdmin(MockHttpServletRequestBuilder p) {
        return como(p, admin, "ADMINISTRADOR");
    }

    /** Reserva y liquida una compra de 10 AAPL a 100: comisión 20, al comisionista 8. */
    private UUID comprar(UUID usuario, UUID comisionista) throws Exception {
        UUID orden = UUID.randomUUID();
        if (conSaldo.add(usuario)) {
            mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                        + "\",\"monto\":20000}"))
                .andExpect(status().isCreated());
        }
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

    private JsonNode pendientes(String hasta) throws Exception {
        return json.readTree(mvc.perform(comoAdmin(get(RUTA + "/pendientes").param("hasta", hasta)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode de(JsonNode cierre, UUID comisionista) {
        for (JsonNode c : cierre.path("comisionistas")) {
            if (comisionista.toString().equals(c.path("comisionistaId").stringValue())) {
                return c;
            }
        }
        return null;
    }

    private static String pago(UUID comisionista, String referencia, String total) {
        return "{\"comisionistaId\":\"" + comisionista + "\",\"hasta\":\"" + HASTA
            + "\",\"fechaPago\":\"" + HASTA + "\",\"referencia\":\"" + referencia + "\""
            + (total == null ? "" : ",\"totalEsperado\":" + total) + "}";
    }

    @Test
    void elCierreAgrupaPorClienteYOrdenYSoloIncluyeLoOcurridoHastaLaFecha() throws Exception {
        UUID comisionista = UUID.randomUUID();
        UUID ana = UUID.randomUUID();
        UUID beto = UUID.randomUUID();
        UUID ordenAna = comprar(ana, comisionista);
        comprar(ana, comisionista);
        comprar(beto, comisionista);
        comprar(ana, null);

        assertThat(de(pendientes(AYER), comisionista)).isNull();
        JsonNode suyo = de(pendientes(HASTA), comisionista);
        assertThat(suyo).isNotNull();
        assertThat(suyo.path("total").decimalValue()).isEqualByComparingTo("24.00");
        assertThat(suyo.path("comisiones").intValue()).isEqualTo(3);
        assertThat(suyo.path("clientes")).hasSize(2);
        JsonNode primero = suyo.path("clientes").get(0);
        assertThat(primero.path("clienteId").stringValue()).isEqualTo(ana.toString());
        assertThat(primero.path("total").decimalValue()).isEqualByComparingTo("16.00");
        assertThat(primero.path("ordenes")).hasSize(2);
        JsonNode masVieja = primero.path("ordenes").get(1);
        assertThat(suyo.path("clientes").get(1).path("clienteId").stringValue()).isEqualTo(beto.toString());
        assertThat(masVieja.path("ordenId").stringValue()).isEqualTo(ordenAna.toString());
        assertThat(masVieja.path("comision").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(masVieja.path("parteComisionista").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(masVieja.path("ticker").stringValue()).isEqualTo("AAPL");
    }

    @Test
    void registrarElPagoLiquidaLasComisionesYQuedaEnElHistorial() throws Exception {
        UUID comisionista = UUID.randomUUID();
        comprar(UUID.randomUUID(), comisionista);
        comprar(UUID.randomUUID(), comisionista);

        String creada = mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "  TRF-001  ", "16.00")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.liquidacion.total").value(16.0))
            .andExpect(jsonPath("$.liquidacion.comisiones").value(2))
            .andExpect(jsonPath("$.liquidacion.referencia").value("TRF-001"))
            .andExpect(jsonPath("$.liquidacion.periodoDesde").value(HASTA))
            .andExpect(jsonPath("$.liquidacion.periodoHasta").value(HASTA))
            .andExpect(jsonPath("$.liquidacion.registradaPor").value(admin.toString()))
            .andExpect(jsonPath("$.clientes.length()").value(2))
            .andReturn().getResponse().getContentAsString();
        String id = json.readTree(creada).path("liquidacion").path("id").stringValue();

        assertThat(de(pendientes(HASTA), comisionista)).isNull();
        mvc.perform(comoAdmin(get(RUTA + "/" + id)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.liquidacion.comisionistaId").value(comisionista.toString()))
            .andExpect(jsonPath("$.clientes[0].ordenes.length()").value(1));
        mvc.perform(comoAdmin(get(RUTA).param("comisionista", comisionista.toString())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.contenido[0].id").value(id));
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-002", null)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("SIN_COMISIONES_PENDIENTES"));
    }

    @Test
    void unTotalDistintoAlPendienteNoRegistraNada() throws Exception {
        UUID comisionista = UUID.randomUUID();
        comprar(UUID.randomUUID(), comisionista);

        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-100", "7.99")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("TOTAL_DESACTUALIZADO"));
        assertThat(de(pendientes(HASTA), comisionista).path("total").decimalValue()).isEqualByComparingTo("8.00");
    }

    @Test
    void laMismaReferenciaNoSeRegistraDosVecesParaElMismoComisionista() throws Exception {
        UUID comisionista = UUID.randomUUID();
        comprar(UUID.randomUUID(), comisionista);
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-200", null)))
            .andExpect(status().isCreated());
        comprar(UUID.randomUUID(), comisionista);

        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-200", null)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("REFERENCIA_REPETIDA"));
        assertThat(de(pendientes(HASTA), comisionista).path("comisiones").intValue()).isEqualTo(1);
    }

    @Test
    void validaLosDatosYElRol() throws Exception {
        UUID comisionista = UUID.randomUUID();
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "X", null)))
            .andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.codigo").value("DATOS_INVALIDOS"));
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"comisionistaId\":\"" + comisionista + "\",\"referencia\":\"TRF-1\"}"))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"comisionistaId\":\"" + comisionista + "\",\"hasta\":\"2999-01-01\","
                    + "\"fechaPago\":\"2026-11-21\",\"referencia\":\"TRF-1\"}"))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-1", "0")))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(como(get(RUTA + "/pendientes"), UUID.randomUUID(), "JUNTA_DIRECTIVA"))
            .andExpect(status().isForbidden());
        mvc.perform(como(post(RUTA), UUID.randomUUID(), "COMISIONISTA").contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-1", null)))
            .andExpect(status().isForbidden());
        mvc.perform(comoAdmin(get(RUTA + "/" + UUID.randomUUID())))
            .andExpect(status().isNotFound());
        mvc.perform(comoAdmin(get(RUTA).param("tamano", "500").param("pagina", "-3")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tamano").value(100))
            .andExpect(jsonPath("$.pagina").value(0));
    }

    @Test
    void elComisionistaVeSuPendienteSusLiquidacionesYSoloLoSuyo() throws Exception {
        UUID comisionista = UUID.randomUUID();
        UUID otro = UUID.randomUUID();
        UUID cliente = UUID.randomUUID();
        UUID pagada = comprar(cliente, comisionista);
        comprar(UUID.randomUUID(), otro);

        mvc.perform(como(get(MIAS + "/pendiente"), comisionista, "COMISIONISTA,INVERSIONISTA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.hasta").value(HASTA))
            .andExpect(jsonPath("$.total").value(8.0))
            .andExpect(jsonPath("$.comisiones").value(1))
            .andExpect(jsonPath("$.clientes[0].clienteId").value(cliente.toString()));
        mvc.perform(como(get(MIAS + "/pendiente").param("hasta", AYER), comisionista, "COMISIONISTA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0.0))
            .andExpect(jsonPath("$.primeraComision").isEmpty())
            .andExpect(jsonPath("$.clientes.length()").value(0));

        String creada = mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-400", "8.00")))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(creada).path("liquidacion").path("id").stringValue();
        UUID pendiente = comprar(cliente, comisionista);

        mvc.perform(como(get(MIAS), comisionista, "COMISIONISTA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.contenido[0].id").value(id))
            .andExpect(jsonPath("$.contenido[0].referencia").value("TRF-400"))
            .andExpect(jsonPath("$.contenido[0].registradaPor").doesNotExist());
        mvc.perform(como(get(MIAS + "/" + id), comisionista, "COMISIONISTA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.liquidacion.total").value(8.0))
            .andExpect(jsonPath("$.liquidacion.registradaPor").doesNotExist())
            .andExpect(jsonPath("$.clientes[0].ordenes[0].ordenId").value(pagada.toString()));
        mvc.perform(como(get(MIAS + "/pendiente"), comisionista, "COMISIONISTA"))
            .andExpect(jsonPath("$.total").value(8.0))
            .andExpect(jsonPath("$.clientes[0].ordenes[0].ordenId").value(pendiente.toString()));

        mvc.perform(como(get(MIAS + "/" + id), otro, "COMISIONISTA"))
            .andExpect(status().isNotFound());
        mvc.perform(como(get(MIAS), otro, "COMISIONISTA"))
            .andExpect(jsonPath("$.total").value(0));
        mvc.perform(como(get(MIAS), comisionista, "INVERSIONISTA"))
            .andExpect(status().isForbidden());
        mvc.perform(como(get(MIAS).param("tamano", "0").param("pagina", "-1"), comisionista, "COMISIONISTA"))
            .andExpect(jsonPath("$.tamano").value(1))
            .andExpect(jsonPath("$.pagina").value(0));

        mvc.perform(get("/interno/comisiones/ordenes").param("ids", pagada + "," + pendiente))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.ordenId == '" + pagada + "')].parteLiquidada").value(8.0))
            .andExpect(jsonPath("$[?(@.ordenId == '" + pagada + "')].liquidacionId").value(id))
            .andExpect(jsonPath("$[?(@.ordenId == '" + pendiente + "')].parteLiquidada").value(0))
            .andExpect(jsonPath("$[?(@.ordenId == '" + pendiente + "')].liquidacionId").value(contains(nullValue())));
    }

    @Test
    void elPagoPublicaComisionistaLiquidadoEnElOutbox() throws Exception {
        UUID comisionista = UUID.randomUUID();
        comprar(UUID.randomUUID(), comisionista);
        String creada = mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-500", null)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(creada).path("liquidacion").path("id").stringValue();

        String payload = jdbc.sql("SELECT payload::text FROM outbox WHERE tipo_evento = 'ComisionistaLiquidado' "
                + "AND agregado_id = :id").param("id", UUID.fromString(id)).query(String.class).single();
        JsonNode e = json.readTree(payload);
        assertThat(e.path("productor").stringValue()).isEqualTo("ms06");
        assertThat(e.path("liquidacionId").stringValue()).isEqualTo(id);
        assertThat(e.path("usuarioId").stringValue()).isEqualTo(comisionista.toString());
        assertThat(e.path("comisionistaId").stringValue()).isEqualTo(comisionista.toString());
        assertThat(e.path("total").stringValue()).isEqualTo("8.00");
        assertThat(e.path("moneda").stringValue()).isEqualTo("USD");
        assertThat(e.path("comisiones").intValue()).isEqualTo(1);
        assertThat(e.path("referencia").stringValue()).isEqualTo("TRF-500");
        assertThat(e.path("fechaPago").stringValue()).isEqualTo(HASTA);
        assertThat(e.path("periodoHasta").stringValue()).isEqualTo(HASTA);
    }

    @Test
    void laLiquidacionEsDefinitiva() throws Exception {
        UUID comisionista = UUID.randomUUID();
        UUID orden = comprar(UUID.randomUUID(), comisionista);
        mvc.perform(comoAdmin(post(RUTA)).contentType(MediaType.APPLICATION_JSON)
                .content(pago(comisionista, "TRF-300", null)))
            .andExpect(status().isCreated());

        String desvincular = "UPDATE comision SET liquidacion_id = NULL WHERE movimiento_id IN "
            + "(SELECT id FROM movimiento WHERE orden_id = :orden)";
        assertThatThrownBy(() -> jdbc.sql(desvincular).param("orden", orden).update())
            .hasStackTraceContaining("ya está liquidada");
        assertThatThrownBy(() -> jdbc.sql("UPDATE comision SET total = total + 1 WHERE movimiento_id IN "
                + "(SELECT id FROM movimiento WHERE orden_id = :orden)").param("orden", orden).update())
            .hasStackTraceContaining("no cambia");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM liquidacion_comisionista WHERE comisionista_id = :c")
                .param("c", comisionista).update())
            .hasStackTraceContaining("append-only");
    }
}
