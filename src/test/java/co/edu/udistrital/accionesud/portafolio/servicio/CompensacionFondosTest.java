package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio;
import co.edu.udistrital.accionesud.portafolio.custodio.CustodioDoble;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoInvalidoException;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio.Resultado;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.util.LinkedHashMap;
import java.util.List;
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
 * Saga de fondos sobre PostgreSQL real: límites del custodio antes de acreditar y reverso
 * cuando ms05 publica {@code TransferenciaRechazada}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CompensacionFondosTest extends PruebaConPostgres {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LiquidacionServicio liquidacion;

    @Autowired
    private LibroContable libro;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @MockitoBean
    private SegundoFactor segundoFactor;

    @MockitoBean
    private Precios precios;

    @MockitoBean
    private PasarelaPagos pagos;

    @MockitoBean
    private Custodio custodio;

    private UUID usuario;

    @BeforeEach
    void usuarioNuevo() {
        usuario = UUID.randomUUID();
        CustodioDoble.todoLiquidado(custodio);
    }

    private MockHttpServletRequestBuilder comoInversionista(MockHttpServletRequestBuilder peticion) {
        return peticion.header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, "INVERSIONISTA")
            .header(UsuarioAutenticado.CABECERA_ESTADO, "ACTIVO");
    }

    /** Los depósitos llegan confirmados por Stripe (ms11); los retiros, con el código. */
    private ResultActions mover(String ruta, String monto) throws Exception {
        if ("/fondos/depositos".equals(ruta)) {
            return mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON)
                .content("{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"monto\":" + monto + "}"));
        }
        return mvc.perform(comoInversionista(post(ruta)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"monto\":" + monto + ",\"codigo\":\"123456\"}"));
    }

    private String idDe(ResultActions resultado) throws Exception {
        return json.readTree(resultado.andReturn().getResponse().getContentAsString()).path("id").stringValue();
    }

    private Resultado rechazo(String movimientoId, String operacion, String monto) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("eventId", UUID.randomUUID().toString());
        cuerpo.put("tipo", "TransferenciaRechazada");
        cuerpo.put("version", 1);
        cuerpo.put("productor", "ms05");
        cuerpo.put("ocurridoEn", "2026-11-09T19:00:00Z");
        cuerpo.put("movimientoId", movimientoId);
        cuerpo.put("usuarioId", usuario.toString());
        cuerpo.put("operacion", operacion);
        cuerpo.put("monto", monto);
        cuerpo.put("codigo", "403");
        cuerpo.put("motivo", "maximum total daily transfer allowed is $50000");
        return liquidacion.procesar(EventoRecibido.de(json.valueToTree(cuerpo)));
    }

    private CuentaSaldo saldo() {
        return libro.cuenta(usuario).orElseThrow();
    }

    private List<String> tipos() {
        return jdbc.sql("SELECT tipo FROM movimiento WHERE usuario_id = :u ORDER BY ocurrido_en, tipo")
            .param("u", usuario).query(String.class).list();
    }

    @Test
    void unDepositoRechazadoPorElCustodioSeRevierteUnaSolaVez() throws Exception {
        String deposito = idDe(mover("/fondos/depositos", "10000").andExpect(status().isCreated()));
        assertThat(saldo().disponible()).isEqualByComparingTo("10000");

        assertThat(rechazo(deposito, "DEPOSITO", "10000.00")).isEqualTo(Resultado.APLICADO);
        assertThat(saldo().disponible()).isEqualByComparingTo("0");
        assertThat(tipos()).containsExactly("DEPOSITO", "REVERSO_DEPOSITO");
        assertThat(jdbc.sql("""
                SELECT payload->>'tipoMovimiento' FROM outbox
                WHERE tipo_evento = 'SaldoActualizado' AND payload->>'usuarioId' = :u
                ORDER BY creado_en DESC LIMIT 1""")
            .param("u", usuario.toString()).query(String.class).single()).isEqualTo("REVERSO_DEPOSITO");

        // Otro evento del mismo movimiento (reentrega de ms05 con otro eventId) no lo revierte dos veces.
        assertThat(rechazo(deposito, "DEPOSITO", "10000.00")).isEqualTo(Resultado.IGNORADO);
        assertThat(saldo().disponible()).isEqualByComparingTo("0");
    }

    @Test
    void unRetiroRechazadoDevuelveElDinero() throws Exception {
        mover("/fondos/depositos", "500").andExpect(status().isCreated());
        String retiro = idDe(mover("/fondos/retiros", "200").andExpect(status().isCreated()));
        assertThat(saldo().disponible()).isEqualByComparingTo("300");

        rechazo(retiro, "RETIRO", "200.00");
        assertThat(saldo().disponible()).isEqualByComparingTo("500");
        assertThat(tipos()).contains("REVERSO_RETIRO");
    }

    @Test
    void elReversoSeRegistraAunqueElUsuarioYaHayaGastadoElDinero() throws Exception {
        String deposito = idDe(mover("/fondos/depositos", "1000").andExpect(status().isCreated()));
        mover("/fondos/retiros", "900").andExpect(status().isCreated());

        rechazo(deposito, "DEPOSITO", "1000.00");
        assertThat(saldo().disponible()).isEqualByComparingTo("-900");
    }

    @Test
    void unRechazoDeUnMovimientoQueNoEsDeFondosOQueNoExisteEsInvalido() {
        assertThatThrownBy(() -> rechazo(UUID.randomUUID().toString(), "DEPOSITO", "1"))
            .isInstanceOf(EventoInvalidoException.class);
        UUID compra = UUID.randomUUID();
        libro.cuentaParaActualizar(usuario, java.time.Instant.now());
        jdbc.sql("""
                INSERT INTO movimiento (id, usuario_id, tipo, monto, ocurrido_en)
                VALUES (:id, :u, 'COMPRA', -10, now())""").param("id", compra).param("u", usuario).update();
        assertThatThrownBy(() -> rechazo(compra.toString(), "DEPOSITO", "10"))
            .isInstanceOf(EventoInvalidoException.class);
    }

    @Test
    void unSegundoDepositoElMismoDiaHabilNoSeAcredita() throws Exception {
        mover("/fondos/depositos", "100").andExpect(status().isCreated());

        mover("/fondos/depositos", "100")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("LIMITE_OPERACIONES"));
        // El retiro es otro sentido: tiene su propio cupo.
        mover("/fondos/retiros", "50").andExpect(status().isCreated());
        assertThat(saldo().disponible()).isEqualByComparingTo("50");
    }

    @Test
    void unDepositoPorEncimaDelLimiteDiarioNoSeAcredita() throws Exception {
        mover("/fondos/depositos", "1000000")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("LIMITE_DIARIO"))
            .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("USD 50000")));
        verify(segundoFactor, never()).verificar(any(), any(OperacionFondos.class), any(), anyString());
        assertThat(libro.cuenta(usuario)).isEmpty();

        mover("/fondos/depositos", "50000").andExpect(status().isCreated());
    }

    @Test
    void niSiquieraEnviaElCodigoSiLaOperacionSuperaElLimite() throws Exception {
        mvc.perform(comoInversionista(post("/fondos/otp")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"operacion\":\"RETIRO\",\"monto\":60000}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("LIMITE_DIARIO"));
        verify(segundoFactor, never()).solicitar(any(), any(), any());
    }
}
