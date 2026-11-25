package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.EstadoTransferencia;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.RetirableCustodio;
import co.edu.udistrital.accionesud.portafolio.custodio.CustodioDoble;
import co.edu.udistrital.accionesud.portafolio.custodio.CustodioNoDisponibleException;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * Retiros por transferencia del custodio, sobre PostgreSQL real: solo se retira lo que Alpaca
 * ya liquidó (ms05 es un doble, {@link Custodio}) y nada pasa por Stripe.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RetirosTransferenciaTest extends PruebaConPostgres {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LibroContable libro;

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

    @MockitoBean
    private Custodio custodio;

    private UUID usuario;

    @BeforeEach
    void usuarioNuevo() {
        usuario = UUID.randomUUID();
        CustodioDoble.todoLiquidado(custodio);
    }

    private MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder peticion) {
        return peticion.header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, "INVERSIONISTA")
            .header(UsuarioAutenticado.CABECERA_ESTADO, "ACTIVO");
    }

    /** Depósito confirmado por Stripe (como lo acredita ms11); devuelve el id del movimiento. */
    private UUID depositar(String monto) throws Exception {
        String cuerpo = mvc.perform(post("/interno/fondos/depositos").contentType(JSON)
                .content("{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"monto\":" + monto + "}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(cuerpo).path("id").stringValue());
    }

    private ResultActions retirar(String monto) throws Exception {
        return mvc.perform(como(post("/fondos/retiros")).contentType(JSON)
            .content("{\"monto\":" + monto + ",\"codigo\":\"123456\"}"));
    }

    private ResultActions pedirCodigo(String monto) throws Exception {
        return mvc.perform(como(post("/fondos/otp")).contentType(JSON)
            .content("{\"operacion\":\"RETIRO\",\"monto\":" + monto + "}"));
    }

    private ResultActions disponible() throws Exception {
        return mvc.perform(como(get("/fondos/retiros/disponible")));
    }

    /** ms05 responde estos estados; los demás movimientos no los tiene registrados. */
    private void custodioResponde(Map<UUID, String> estados) {
        doAnswer(i -> {
            Map<UUID, EstadoTransferencia> r = new HashMap<>();
            estados.forEach((id, estado) -> r.put(id, new EstadoTransferencia(id, estado)));
            return r;
        }).when(custodio).estados(any());
    }

    private void custodioCaido() {
        doThrow(new CustodioNoDisponibleException("caído", null)).when(custodio).estados(any());
        doThrow(new CustodioNoDisponibleException("caído", null)).when(custodio).retirable(any());
    }

    /** Alpaca deja retirar {@code efectivo} (null: no lo informa) y libera la retención en {@code libera}. */
    private void alpacaDejaRetirar(String efectivo, Instant libera) {
        doReturn(new RetirableCustodio(efectivo == null ? null : new BigDecimal(efectivo), libera))
            .when(custodio).retirable(usuario);
    }

    /**
     * Movimiento de hace {@code dias} días (el libro es append-only: se inserta con la fecha
     * vieja). Un depósito también suma al saldo.
     */
    private UUID antiguo(TipoMovimiento tipo, String monto, int dias) {
        Instant ahora = Instant.now();
        BigDecimal valor = new BigDecimal(monto);
        CuentaSaldo cuenta = libro.cuentaParaActualizar(usuario, ahora);
        if (tipo == TipoMovimiento.DEPOSITO) {
            libro.guardar(cuenta.mover(valor, BigDecimal.ZERO, ahora));
        }
        BigDecimal conSigno = tipo == TipoMovimiento.DEPOSITO ? valor : valor.negate();
        Movimiento m = new Movimiento(UUID.randomUUID(), usuario, tipo, null, null, conSigno, null, null, null, null,
            ahora.minus(dias, ChronoUnit.DAYS));
        libro.insertar(m);
        return m.id();
    }

    private BigDecimal saldo() {
        return libro.cuenta(usuario).orElseThrow().disponible();
    }

    @Test
    void elRetiroSaleCompletoPorTransferenciaSinTocarStripe() throws Exception {
        depositar("100");
        retirar("60").andExpect(status().isCreated())
            .andExpect(jsonPath("$.tipo").value("RETIRO"))
            .andExpect(jsonPath("$.monto").value(-60.00))
            .andExpect(jsonPath("$.aTarjeta").doesNotExist());
        assertThat(saldo()).isEqualByComparingTo("40");
        assertThat(jdbc.sql("SELECT tipo_evento FROM outbox WHERE payload->>'usuarioId' = :u")
            .param("u", usuario.toString()).query(String.class).list()).contains("FondosRetirados");
        verify(pagos, never()).crearCheckout(any(), any());
        verify(pagos, never()).devolverDeposito(any(), any(), any());
    }

    @Test
    void loQueAlpacaRetieneNoSePuedeRetirarYSeSabeCuandoSeLibera() throws Exception {
        antiguo(TipoMovimiento.DEPOSITO, "100", 3);
        depositar("50");
        Instant libera = Instant.parse("2026-11-25T14:30:00Z");
        alpacaDejaRetirar("100", libera);

        disponible().andExpect(status().isOk())
            .andExpect(jsonPath("$.disponible").value(150.00))
            .andExpect(jsonPath("$.retirable").value(100.00))
            .andExpect(jsonPath("$.enLiquidacion").value(50.00))
            .andExpect(jsonPath("$.liberaEn").value("2026-11-25T14:30:00Z"));

        pedirCodigo("120").andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("FONDOS_EN_LIQUIDACION"));
        verify(segundoFactor, never()).solicitar(any(), any(), any());
        retirar("120").andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("FONDOS_EN_LIQUIDACION"));
        verify(segundoFactor, never()).verificar(eq(usuario), eq(OperacionFondos.RETIRO), any(), anyString());
        assertThat(saldo()).isEqualByComparingTo("150");

        retirar("100").andExpect(status().isCreated());
        assertThat(saldo()).isEqualByComparingTo("50");
    }

    @Test
    void loRetirableNoPasaDelSaldoNiDeLoQueAlpacaDeja() throws Exception {
        depositar("100");
        // Alpaca tiene más efectivo (otras operaciones): manda el saldo de la app.
        alpacaDejaRetirar("1000", null);
        disponible().andExpect(jsonPath("$.retirable").value(100.00))
            .andExpect(jsonPath("$.enLiquidacion").value(0))
            .andExpect(jsonPath("$.liberaEn").doesNotExist());

        // Todo retenido y el usuario ya usó parte del dinero: lo retenido no pasa del saldo.
        alpacaDejaRetirar("0", Instant.parse("2026-11-30T14:30:00Z"));
        jdbc.sql("UPDATE cuenta_saldo SET disponible = 20 WHERE usuario_id = :u").param("u", usuario).update();
        disponible().andExpect(jsonPath("$.disponible").value(20))
            .andExpect(jsonPath("$.retirable").value(0))
            .andExpect(jsonPath("$.enLiquidacion").value(20.00));
    }

    @Test
    void siElBrokerNoInformaLoRetirableNoSeLimita() throws Exception {
        depositar("100");
        alpacaDejaRetirar(null, null);
        disponible().andExpect(jsonPath("$.retirable").value(100.00));
        retirar("100").andExpect(status().isCreated());
    }

    @Test
    void siMs05NoRespondeElRetiroNoSeHace() throws Exception {
        depositar("100");
        custodioCaido();
        retirar("10").andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.codigo").value("CUSTODIO_NO_DISPONIBLE"));
        disponible().andExpect(status().isServiceUnavailable());
        assertThat(saldo()).isEqualByComparingTo("100");
    }

    @Test
    void elDetalleDeUnRetiroDiceSiYaLlegoAlBanco() throws Exception {
        depositar("100");
        String id = json.readTree(retirar("40").andExpect(status().isCreated()).andReturn().getResponse()
            .getContentAsString()).path("id").stringValue();

        custodioResponde(Map.of(UUID.fromString(id), "ENVIADA"));
        mvc.perform(como(get("/fondos/movimientos/" + id))).andExpect(status().isOk())
            .andExpect(jsonPath("$.transferencia").value("ENVIADA"));

        custodioResponde(Map.of());
        mvc.perform(como(get("/fondos/movimientos/" + id)))
            .andExpect(jsonPath("$.transferencia").value("PENDIENTE"));

        custodioCaido();
        mvc.perform(como(get("/fondos/movimientos/" + id))).andExpect(status().isOk())
            .andExpect(jsonPath("$.transferencia").doesNotExist());
    }

    @Test
    void unRetiroAnteriorAMs05NoTieneEstadoDeTransferencia() throws Exception {
        UUID viejo = antiguo(TipoMovimiento.RETIRO, "10", 30);
        custodioResponde(Map.of());
        mvc.perform(como(get("/fondos/movimientos/" + viejo))).andExpect(status().isOk())
            .andExpect(jsonPath("$.transferencia").doesNotExist());
    }
}
