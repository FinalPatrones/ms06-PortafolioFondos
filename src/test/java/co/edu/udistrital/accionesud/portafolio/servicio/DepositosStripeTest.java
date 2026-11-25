package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.pagos.PagosNoDisponiblesException;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.CheckoutDeposito;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.EstadoDeposito;
import co.edu.udistrital.accionesud.portafolio.pagos.ReembolsoRechazadoException;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Depósitos con Stripe y retiros con reembolso a la tarjeta, sobre PostgreSQL real. ms11 es un
 * doble ({@link PasarelaPagos}); los endpoints internos se llaman como lo haría ms11.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DepositosStripeTest extends PruebaConPostgres {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LibroContable libro;

    @Autowired
    private LiquidacionServicio liquidacion;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @MockitoBean
    private PasarelaPagos pagos;

    @MockitoBean
    private SegundoFactor segundoFactor;

    @MockitoBean
    private Precios precios;

    private UUID usuario;

    @BeforeEach
    void usuarioNuevo() {
        usuario = UUID.randomUUID();
        when(pagos.reembolsar(any(), any(), any())).thenReturn(BigDecimal.ZERO);
    }

    private MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder peticion, String estado) {
        return peticion.header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, "INVERSIONISTA")
            .header(UsuarioAutenticado.CABECERA_ESTADO, estado);
    }

    private ResultActions checkout(String monto) throws Exception {
        return mvc.perform(como(post("/fondos/depositos/checkout"), "ACTIVO").contentType(JSON)
            .content("{\"monto\":" + monto + "}"));
    }

    private ResultActions acreditar(UUID deposito, String monto) throws Exception {
        return mvc.perform(post("/interno/fondos/depositos").contentType(JSON)
            .content("{\"depositoId\":\"" + deposito + "\",\"usuarioId\":\"" + usuario + "\",\"monto\":"
                + monto + "}"));
    }

    private ResultActions retirar(String monto) throws Exception {
        return mvc.perform(como(post("/fondos/retiros"), "ACTIVO").contentType(JSON)
            .content("{\"monto\":" + monto + ",\"codigo\":\"123456\"}"));
    }

    private ResultActions reverso(String cuerpo) throws Exception {
        return mvc.perform(post("/interno/fondos/reversos").contentType(JSON).content(cuerpo));
    }

    private BigDecimal disponible() {
        return libro.cuenta(usuario).orElseThrow().disponible();
    }

    private List<String> tipos() {
        return jdbc.sql("SELECT tipo FROM movimiento WHERE usuario_id = :u ORDER BY ocurrido_en, tipo")
            .param("u", usuario).query(String.class).list();
    }

    // ------------------------------------------------------------------ depósito

    @Test
    void elCheckoutValidaYDevuelveLaUrlDeStripeSinMoverSaldo() throws Exception {
        UUID deposito = UUID.randomUUID();
        when(pagos.crearCheckout(usuario, new BigDecimal("250.50")))
            .thenReturn(new CheckoutDeposito(deposito, "https://checkout.stripe.com/c/pay/cs_1"));

        checkout("250.5").andExpect(status().isCreated())
            .andExpect(jsonPath("$.depositoId").value(deposito.toString()))
            .andExpect(jsonPath("$.url").value("https://checkout.stripe.com/c/pay/cs_1"));
        assertThat(libro.cuenta(usuario)).isEmpty();
    }

    @Test
    void elCheckoutRechazaCuentasNoActivasMontosInvalidosYLimites() throws Exception {
        mvc.perform(como(post("/fondos/depositos/checkout"), "OPERACIONES_RESTRINGIDAS").contentType(JSON)
            .content("{\"monto\":10}")).andExpect(status().isForbidden());
        checkout("0.10").andExpect(status().isBadRequest());
        checkout("60000").andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("LIMITE_DIARIO"));

        acreditar(UUID.randomUUID(), "100").andExpect(status().isCreated());
        checkout("100").andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("LIMITE_OPERACIONES"));
        verify(pagos, never()).crearCheckout(any(), any());
    }

    @Test
    void siLaPasarelaNoRespondeElCheckoutEs503() throws Exception {
        when(pagos.crearCheckout(any(), any())).thenThrow(new PagosNoDisponiblesException("caído", null));
        checkout("100").andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.codigo").value("PAGOS_NO_DISPONIBLES"));
    }

    @Test
    void elDepositoConCodigoYaNoExiste() throws Exception {
        mvc.perform(como(post("/fondos/depositos"), "ACTIVO").contentType(JSON)
                .content("{\"monto\":50,\"codigo\":\"123456\"}"))
            .andExpect(status().isGone())
            .andExpect(jsonPath("$.codigo").value("DEPOSITO_POR_STRIPE"));
        mvc.perform(como(post("/fondos/otp"), "ACTIVO").contentType(JSON)
                .content("{\"operacion\":\"DEPOSITO\",\"monto\":50}"))
            .andExpect(status().isGone());
        verify(segundoFactor, never()).solicitar(any(), any(), any());
    }

    @Test
    void ms11AcreditaElDepositoUnaSolaVezYUnSegundoDelDiaSeRechaza() throws Exception {
        UUID deposito = UUID.randomUUID();
        acreditar(deposito, "100").andExpect(status().isCreated()).andExpect(jsonPath("$.tipo").value("DEPOSITO"));
        acreditar(deposito, "100").andExpect(status().isOk());
        assertThat(disponible()).isEqualByComparingTo("100");
        assertThat(libro.existeReferencia(FondosServicio.PREFIJO_STRIPE + deposito)).isTrue();

        // Dos sesiones abiertas el mismo día: la segunda no se acredita y ms11 devuelve el pago.
        acreditar(UUID.randomUUID(), "50").andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("LIMITE_OPERACIONES"));
        assertThat(disponible()).isEqualByComparingTo("100");
        mvc.perform(post("/interno/fondos/depositos").contentType(JSON).content("{\"monto\":1}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void elEstadoDelDepositoDiceSiYaSeAcredito() throws Exception {
        UUID deposito = UUID.randomUUID();
        when(pagos.consultar(usuario, deposito))
            .thenReturn(new EstadoDeposito(deposito, "pagado", new BigDecimal("100"), null));
        mvc.perform(como(get("/fondos/depositos/" + deposito), "ACTIVO")).andExpect(status().isOk())
            .andExpect(jsonPath("$.estado").value("pagado"))
            .andExpect(jsonPath("$.acreditado").value(false));
        acreditar(deposito, "100").andExpect(status().isCreated());
        mvc.perform(como(get("/fondos/depositos/" + deposito), "ACTIVO"))
            .andExpect(jsonPath("$.acreditado").value(true));

        UUID ajeno = UUID.randomUUID();
        when(pagos.consultar(usuario, ajeno)).thenThrow(
            new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO, "El depósito no existe"));
        mvc.perform(como(get("/fondos/depositos/" + ajeno), "ACTIVO")).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ retiro

    @Test
    void elRetiroDevuelveATarjetaLoQueSePuedeYElRestoPorTransferencia() throws Exception {
        acreditar(UUID.randomUUID(), "100").andExpect(status().isCreated());
        when(pagos.reembolsar(eq(usuario), any(), eq(new BigDecimal("50.00")))).thenReturn(new BigDecimal("30"));

        String respuesta = retirar("50").andExpect(status().isCreated())
            .andExpect(jsonPath("$.monto").value(-50.00))
            .andExpect(jsonPath("$.aTarjeta").value(30))
            .andExpect(jsonPath("$.porTransferencia").value(20))
            .andReturn().getResponse().getContentAsString();
        ArgumentCaptor<UUID> movimiento = ArgumentCaptor.forClass(UUID.class);
        verify(pagos).reembolsar(eq(usuario), movimiento.capture(), any());
        assertThat(json.readTree(respuesta).path("id").stringValue()).isEqualTo(movimiento.getValue().toString());
        assertThat(disponible()).isEqualByComparingTo("50");
    }

    @Test
    void siStripeRechazaElReembolsoNoSeDescuentaNada() throws Exception {
        acreditar(UUID.randomUUID(), "100").andExpect(status().isCreated());
        doThrow(new ReembolsoRechazadoException("rechazado")).when(pagos).reembolsar(any(), any(), any());
        retirar("40").andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("REEMBOLSO_RECHAZADO"));
        assertThat(disponible()).isEqualByComparingTo("100");
        assertThat(tipos()).containsExactly("DEPOSITO");

        doThrow(new PagosNoDisponiblesException("caído", null)).when(pagos).reembolsar(any(), any(), any());
        retirar("40").andExpect(status().isServiceUnavailable());
        assertThat(disponible()).isEqualByComparingTo("100");
    }

    @Test
    void elReembolsableEsInformativoYNoFallaSiLaPasarelaNoResponde() throws Exception {
        when(pagos.reembolsable(usuario)).thenReturn(new BigDecimal("70"));
        mvc.perform(como(get("/fondos/retiros/reembolsable"), "ACTIVO"))
            .andExpect(jsonPath("$.reembolsableTarjeta").value(70));
        when(pagos.reembolsable(usuario)).thenThrow(new PagosNoDisponiblesException("caído", null));
        mvc.perform(como(get("/fondos/retiros/reembolsable"), "ACTIVO")).andExpect(status().isOk())
            .andExpect(jsonPath("$.reembolsableTarjeta").doesNotExist());
    }

    // ------------------------------------------------------------------ reversos de Stripe

    @Test
    void unContracargoRevierteParteDelDepositoUnaSolaVez() throws Exception {
        UUID deposito = UUID.randomUUID();
        acreditar(deposito, "100").andExpect(status().isCreated());
        String cuerpo = "{\"referencia\":\"STRIPE_DISPUTA:dp_1\",\"usuarioId\":\"" + usuario
            + "\",\"tipo\":\"DEPOSITO\",\"depositoId\":\"" + deposito + "\",\"monto\":40,\"motivo\":\"Contracargo\"}";
        reverso(cuerpo).andExpect(status().isOk()).andExpect(jsonPath("$.tipo").value("REVERSO_DEPOSITO"))
            .andExpect(jsonPath("$.monto").value(-40.00));
        reverso(cuerpo).andExpect(status().isOk());
        assertThat(disponible()).isEqualByComparingTo("60");
        assertThat(tipos()).containsExactly("DEPOSITO", "REVERSO_DEPOSITO");
    }

    @Test
    void unReembolsoFallidoDevuelveElRetiroAlSaldo() throws Exception {
        acreditar(UUID.randomUUID(), "100").andExpect(status().isCreated());
        String id = json.readTree(retirar("30").andExpect(status().isCreated()).andReturn().getResponse()
            .getContentAsString()).path("id").stringValue();
        reverso("{\"referencia\":\"STRIPE_REEMBOLSO_FALLIDO:r1\",\"usuarioId\":\"" + usuario
                + "\",\"tipo\":\"RETIRO\",\"movimientoId\":\"" + id + "\",\"monto\":30}")
            .andExpect(status().isOk()).andExpect(jsonPath("$.tipo").value("REVERSO_RETIRO"));
        assertThat(disponible()).isEqualByComparingTo("100");
    }

    @Test
    void unReversoSinOriginalODatosInvalidosSeRechaza() throws Exception {
        reverso("{\"referencia\":\"X1\",\"usuarioId\":\"" + usuario + "\",\"tipo\":\"DEPOSITO\",\"depositoId\":\""
            + UUID.randomUUID() + "\",\"monto\":10}").andExpect(status().isNotFound());
        reverso("{\"referencia\":\"X2\",\"usuarioId\":\"" + usuario + "\",\"tipo\":\"COMPRA\",\"monto\":10}")
            .andExpect(status().isUnprocessableContent());
        reverso("{\"referencia\":\"X3\",\"usuarioId\":\"" + usuario + "\",\"tipo\":\"RETIRO\",\"monto\":10}")
            .andExpect(status().isUnprocessableContent());
        reverso("{\"referencia\":\"X4\",\"usuarioId\":\"" + usuario + "\",\"tipo\":\"DEPOSITO\",\"monto\":10}")
            .andExpect(status().isUnprocessableContent());
    }

    @Test
    void siElCustodioRechazaUnDepositoDeStripeElPagoVuelveALaTarjeta() throws Exception {
        UUID deposito = UUID.randomUUID();
        String movimiento = json.readTree(acreditar(deposito, "100").andExpect(status().isCreated()).andReturn()
            .getResponse().getContentAsString()).path("id").stringValue();

        liquidacion.procesar(EventoRecibido.de(json.valueToTree(rechazo(movimiento, "DEPOSITO", "100.00"))));
        assertThat(disponible()).isEqualByComparingTo("0");
        verify(pagos).devolverDeposito(eq(usuario), eq(deposito), anyString());

        // Si ms11 no responde, el reverso igual queda hecho.
        UUID otro = UUID.randomUUID();
        usuario = UUID.randomUUID();
        String segundo = json.readTree(acreditar(otro, "20").andReturn().getResponse().getContentAsString())
            .path("id").stringValue();
        doThrow(new PagosNoDisponiblesException("caído", null)).when(pagos).devolverDeposito(any(), any(), any());
        liquidacion.procesar(EventoRecibido.de(json.valueToTree(rechazo(segundo, "DEPOSITO", "20.00"))));
        assertThat(disponible()).isEqualByComparingTo("0");
    }

    private Map<String, Object> rechazo(String movimientoId, String operacion, String monto) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("eventId", UUID.randomUUID().toString());
        cuerpo.put("tipo", "TransferenciaRechazada");
        cuerpo.put("version", 1);
        cuerpo.put("productor", "ms05");
        cuerpo.put("ocurridoEn", "2026-11-25T19:00:00Z");
        cuerpo.put("movimientoId", movimientoId);
        cuerpo.put("usuarioId", usuario.toString());
        cuerpo.put("operacion", operacion);
        cuerpo.put("monto", monto);
        cuerpo.put("codigo", "RETURNED");
        cuerpo.put("motivo", "La transferencia fue devuelta por el custodio");
        return cuerpo;
    }
}
