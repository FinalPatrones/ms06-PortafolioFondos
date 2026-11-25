package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio;
import co.edu.udistrital.accionesud.portafolio.custodio.CustodioDoble;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios.Precio;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoInvalidoException;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.OtpRechazadoException;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio.Resultado;
import co.edu.udistrital.accionesud.portafolio.web.UsuarioAutenticado;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * El libro de punta a punta sobre PostgreSQL real: depósitos con OTP, reservas de la
 * saga, liquidación parcial y total, venta con PyG, compensación e idempotencia.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LibroIntegracionTest extends PruebaConPostgres {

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

    // ------------------------------------------------------------------ ayudas

    private MockHttpServletRequestBuilder comoInversionista(MockHttpServletRequestBuilder peticion) {
        return peticion.header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, "INVERSIONISTA")
            .header(UsuarioAutenticado.CABECERA_ESTADO, "ACTIVO");
    }

    /** Depósito confirmado por Stripe (ms11 llama a /interno/fondos/depositos). */
    private void depositar(String monto) throws Exception {
        mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON)
                .content("{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"monto\":" + monto + "}"))
            .andExpect(status().isCreated());
    }

    private String reservar(UUID orden, String lado, String ticker, String cantidad, String monto)
            throws Exception {
        String cuerpo = "{\"ordenId\":\"" + orden + "\",\"usuarioId\":\"" + usuario + "\",\"lado\":\"" + lado
            + "\",\"ticker\":\"" + ticker + "\",\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":" + cantidad
            + (monto == null ? "" : ",\"monto\":" + monto) + "}";
        String respuesta = mvc.perform(post("/interno/reservas").contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(respuesta).path("reservaId").stringValue();
    }

    private Resultado evento(String tipo, UUID orden, String reserva, Map<String, Object> datos) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("eventId", UUID.randomUUID().toString());
        cuerpo.put("tipo", tipo);
        cuerpo.put("version", 1);
        cuerpo.put("productor", "ms05");
        cuerpo.put("ocurridoEn", "2026-11-05T14:31:02Z");
        cuerpo.put("ordenId", orden.toString());
        cuerpo.put("usuarioId", usuario.toString());
        cuerpo.put("reservaId", reserva);
        cuerpo.put("mercadoCodigo", "NASDAQ");
        cuerpo.putAll(datos);
        return liquidacion.procesar(EventoRecibido.de(json.valueToTree(cuerpo)));
    }

    private static Map<String, Object> ejecucion(String lado, String ticker, String cantidad, String precio,
            String pendiente) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("lado", lado);
        d.put("ticker", ticker);
        d.put("cantidadEjecutada", cantidad);
        d.put("precioEjecucion", precio);
        d.put("cantidadPendiente", pendiente);
        d.put("ejecucionId", UUID.randomUUID().toString());
        return d;
    }

    private CuentaSaldo saldo() {
        return libro.cuenta(usuario).orElseThrow();
    }

    private String estadoReserva(String reserva) {
        return jdbc.sql("SELECT estado FROM reserva WHERE id = CAST(:id AS UUID)").param("id", reserva)
            .query(String.class).single();
    }

    private List<String> eventosPublicados() {
        return jdbc.sql("SELECT tipo_evento FROM outbox WHERE payload->>'usuarioId' = :u ORDER BY creado_en")
            .param("u", usuario.toString()).query(String.class).list();
    }

    // ------------------------------------------------------------------ depósitos y retiros

    @Test
    void unDepositoDeStripeSeAcreditaYPublicaLosEventos() throws Exception {
        depositar("1000.00");

        mvc.perform(comoInversionista(get("/fondos/saldo")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.disponible").value(1000.00))
            .andExpect(jsonPath("$.reservado").value(0))
            .andExpect(jsonPath("$.total").value(1000.00));
        verify(segundoFactor, never()).verificar(any(), any(), any(), anyString());
        assertThat(eventosPublicados()).containsExactly("FondosDepositados", "SaldoActualizado");
    }

    @Test
    void elMismoDepositoDeStripeNoSeAcreditaDosVeces() throws Exception {
        String cuerpo = "{\"depositoId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
            + "\",\"monto\":50}";
        mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON).content(cuerpo))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tipo").value("DEPOSITO"));
        mvc.perform(post("/interno/fondos/depositos").contentType(MediaType.APPLICATION_JSON).content(cuerpo))
            .andExpect(status().isOk());
        assertThat(saldo().disponible()).isEqualByComparingTo("50");
    }

    @Test
    void unCodigoIncorrectoNoMueveElSaldo() throws Exception {
        depositar("100");
        doThrow(new OtpRechazadoException(HttpStatus.UNAUTHORIZED, "Código incorrecto", 2, null))
            .when(segundoFactor).verificar(any(), any(), any(), anyString());

        mvc.perform(comoInversionista(post("/fondos/retiros")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"monto\":50,\"codigo\":\"000000\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.intentosRestantes").value(2));
        assertThat(saldo().disponible()).isEqualByComparingTo("100");
    }

    @Test
    void noRetiraMasDeLoDisponibleYNiSiquieraPideValidarElCodigo() throws Exception {
        depositar("100");

        mvc.perform(comoInversionista(post("/fondos/retiros")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"monto\":100.01,\"codigo\":\"123456\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("FONDOS_INSUFICIENTES"));
        verify(segundoFactor, never()).verificar(eq(usuario), eq(OperacionFondos.RETIRO), any(), anyString());

        mvc.perform(comoInversionista(post("/fondos/retiros")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"monto\":40,\"codigo\":\"123456\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.monto").value(-40.00));
        assertThat(saldo().disponible()).isEqualByComparingTo("60");
        assertThat(eventosPublicados()).contains("FondosRetirados");
    }

    @Test
    void unRestringidoNoMueveFondosYSinCabecerasNoHayUsuario() throws Exception {
        mvc.perform(post("/fondos/depositos/checkout").header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
                .header(UsuarioAutenticado.CABECERA_ROLES, "INVERSIONISTA")
                .header(UsuarioAutenticado.CABECERA_ESTADO, "OPERACIONES_RESTRINGIDAS")
                .contentType(MediaType.APPLICATION_JSON).content("{\"monto\":50}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/fondos/saldo")).andExpect(status().isUnauthorized());
    }

    @Test
    void elSaldoDeQuienNuncaOperoEsCero() throws Exception {
        mvc.perform(comoInversionista(get("/fondos/saldo")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0))
            .andExpect(jsonPath("$.moneda").value("USD"));
    }

    // ------------------------------------------------------------------ saga de compra

    @Test
    void compraConEjecucionParcialYTotalLiquidaCadaPorcionYLiberaElSobrante() throws Exception {
        depositar("10000");
        UUID orden = UUID.randomUUID();
        String reserva = reservar(orden, "COMPRA", "AAPL", "10", "2400.00");
        assertThat(saldo().disponible()).isEqualByComparingTo("7600.00");
        assertThat(saldo().reservado()).isEqualByComparingTo("2400.00");

        // 4 a 228.41: valor 913.64, comisión 2 % 18.27 → 931.91 de la reserva.
        assertThat(evento("OrdenEjecucionParcial", orden, reserva,
            ejecucion("COMPRA", "AAPL", "4", "228.41", "6"))).isEqualTo(Resultado.APLICADO);
        assertThat(saldo().reservado()).isEqualByComparingTo("1468.09");
        assertThat(estadoReserva(reserva)).isEqualTo("ACTIVA");

        // 6 a 228.50: valor 1371.00, comisión 27.42 → 1398.42; sobran 69.67 que vuelven al disponible.
        evento("OrdenEjecutada", orden, reserva, ejecucion("COMPRA", "AAPL", "6", "228.50", "0"));
        assertThat(saldo().reservado()).isEqualByComparingTo("0");
        assertThat(saldo().disponible()).isEqualByComparingTo("7669.67");
        assertThat(estadoReserva(reserva)).isEqualTo("CONSUMIDA");

        var posicion = libro.posicion(usuario, "AAPL").orElseThrow();
        assertThat(posicion.cantidad()).isEqualByComparingTo("10");
        assertThat(posicion.costoPromedio()).isEqualByComparingTo("228.4640");
        assertThat(eventosPublicados()).contains("PortafolioActualizado", "ComisionLiquidada");

        // Comisión real de la orden para ms12: suma de las dos ejecuciones; las no ejecutadas no salen.
        mvc.perform(get("/interno/comisiones/ordenes").param("ids", orden + "," + UUID.randomUUID()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].ordenId").value(orden.toString()))
            .andExpect(jsonPath("$[0].base").value(2284.64))
            .andExpect(jsonPath("$[0].total").value(45.69))
            .andExpect(jsonPath("$[0].parteComisionista").value(0));

        mvc.perform(comoInversionista(get("/fondos/movimientos")).param("tipo", "COMPRA"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].monto").value(-1398.42));
        // Desglose de la posición en el portafolio: solo las compras de ese ticker (sin importar mayúsculas).
        mvc.perform(comoInversionista(get("/fondos/movimientos")).param("tipo", "COMPRA").param("ticker", "aapl"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].ticker").value("AAPL"));
        mvc.perform(comoInversionista(get("/fondos/movimientos")).param("ticker", "KO"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void unEventoRepetidoNoMueveDineroDosVeces() throws Exception {
        depositar("1000");
        UUID orden = UUID.randomUUID();
        String reserva = reservar(orden, "COMPRA", "MSFT", "1", "500");
        Map<String, Object> cuerpo = new LinkedHashMap<>(ejecucion("COMPRA", "MSFT", "1", "431.15", "0"));
        cuerpo.put("eventId", UUID.randomUUID().toString());
        cuerpo.put("tipo", "OrdenEjecutada");
        cuerpo.put("ordenId", orden.toString());
        cuerpo.put("reservaId", reserva);
        EventoRecibido mismo = EventoRecibido.de(json.valueToTree(cuerpo));

        assertThat(liquidacion.procesar(mismo)).isEqualTo(Resultado.APLICADO);
        assertThat(liquidacion.procesar(mismo)).isEqualTo(Resultado.REPETIDO);
        // Otro eventId con la misma ejecución tampoco se aplica (referencia única del movimiento).
        cuerpo.put("eventId", UUID.randomUUID().toString());
        liquidacion.procesar(EventoRecibido.de(json.valueToTree(cuerpo)));

        assertThat(saldo().total()).isEqualByComparingTo("560.23");
        assertThat(libro.posicion(usuario, "MSFT").orElseThrow().cantidad()).isEqualByComparingTo("1");
    }

    @Test
    void sinFondosSuficientesLaReservaSeRechaza() throws Exception {
        depositar("100");
        mvc.perform(post("/interno/reservas").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ordenId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"lado\":\"COMPRA\",\"ticker\":\"AAPL\",\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":1,"
                    + "\"monto\":233}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("FONDOS_INSUFICIENTES"));
        mvc.perform(post("/interno/reservas").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ordenId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"lado\":\"COMPRA\",\"ticker\":\"AAPL\",\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":1}"))
            .andExpect(status().isUnprocessableContent());
    }

    @Test
    void reservarEsIdempotentePorOrden() throws Exception {
        depositar("1000");
        UUID orden = UUID.randomUUID();
        String primera = reservar(orden, "COMPRA", "AAPL", "1", "300");
        assertThat(reservar(orden, "COMPRA", "AAPL", "1", "300")).isEqualTo(primera);
        assertThat(saldo().reservado()).isEqualByComparingTo("300");
    }

    @Test
    void unRechazoDelBrokerDevuelveTodoLoReservado() throws Exception {
        depositar("1000");
        UUID orden = UUID.randomUUID();
        String reserva = reservar(orden, "COMPRA", "AAPL", "2", "470");

        Map<String, Object> datos = Map.of("lado", "COMPRA", "ticker", "AAPL", "origen", "BROKER",
            "motivo", "insufficient buying power");
        assertThat(evento("OrdenRechazada", orden, reserva, datos)).isEqualTo(Resultado.APLICADO);

        assertThat(saldo().disponible()).isEqualByComparingTo("1000");
        assertThat(saldo().reservado()).isEqualByComparingTo("0");
        assertThat(estadoReserva(reserva)).isEqualTo("LIBERADA");
        // Una cancelación posterior ya no tiene nada que liberar.
        assertThat(evento("OrdenCancelada", orden, reserva, Map.of("motivo", "USUARIO")))
            .isEqualTo(Resultado.APLICADO);
        assertThat(saldo().disponible()).isEqualByComparingTo("1000");
    }

    @Test
    void ms04PuedeLiberarLaReservaPorLaApi() throws Exception {
        depositar("500");
        String reserva = reservar(UUID.randomUUID(), "COMPRA", "AAPL", "1", "250");
        mvc.perform(delete("/interno/reservas/" + reserva))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.estado").value("LIBERADA"));
        assertThat(saldo().disponible()).isEqualByComparingTo("500");
        mvc.perform(delete("/interno/reservas/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void unEventoSinReservaEsInvalidoOSeIgnora() {
        UUID orden = UUID.randomUUID();
        assertThatThrownBy(() -> evento("OrdenEjecutada", orden, null,
            ejecucion("COMPRA", "AAPL", "1", "100", "0"))).isInstanceOf(EventoInvalidoException.class);
        assertThat(evento("OrdenRechazada", UUID.randomUUID(), null, Map.of("motivo", "x")))
            .isEqualTo(Resultado.IGNORADO);
        assertThat(evento("OrdenCreada", UUID.randomUUID(), null, Map.of())).isEqualTo(Resultado.IGNORADO);
    }

    // ------------------------------------------------------------------ venta

    @Test
    void ventaValidaLasAccionesLibresYRegistraLaGananciaRealizada() throws Exception {
        depositar("5000");
        UUID compra = UUID.randomUUID();
        String r1 = reservar(compra, "COMPRA", "NVDA", "10", "1100");
        evento("OrdenEjecutada", compra, r1, ejecucion("COMPRA", "NVDA", "10", "100", "0"));

        mvc.perform(post("/interno/fondos/validar").contentType(MediaType.APPLICATION_JSON)
                .content("{\"usuarioId\":\"" + usuario + "\",\"lado\":\"VENTA\",\"ticker\":\"NVDA\",\"cantidad\":11}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.suficiente").value(false));
        mvc.perform(post("/interno/reservas").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ordenId\":\"" + UUID.randomUUID() + "\",\"usuarioId\":\"" + usuario
                    + "\",\"lado\":\"VENTA\",\"ticker\":\"NVDA\",\"mercadoCodigo\":\"NASDAQ\",\"cantidad\":11}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.codigo").value("ACCIONES_INSUFICIENTES"));

        UUID venta = UUID.randomUUID();
        String r2 = reservar(venta, "VENTA", "NVDA", "4", null);
        assertThat(libro.posicion(usuario, "NVDA").orElseThrow().libre()).isEqualByComparingTo("6");
        BigDecimal antes = saldo().disponible();

        // 4 a 120: valor 480, comisión 9.60 → ingreso 470.40; costo 400 → ganancia 70.40.
        evento("OrdenEjecutada", venta, r2, ejecucion("VENTA", "NVDA", "4", "120", "0"));
        assertThat(saldo().disponible()).isEqualByComparingTo(antes.add(new BigDecimal("470.40")));
        var posicion = libro.posicion(usuario, "NVDA").orElseThrow();
        assertThat(posicion.cantidad()).isEqualByComparingTo("6");
        assertThat(posicion.cantidadReservada()).isEqualByComparingTo("0");

        String movimientos = mvc.perform(comoInversionista(get("/fondos/movimientos")).param("tipo", "VENTA"))
            .andReturn().getResponse().getContentAsString();
        String id = json.readTree(movimientos).get(0).path("id").stringValue();
        mvc.perform(comoInversionista(get("/fondos/movimientos/" + id)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.valor").value(480.00))
            .andExpect(jsonPath("$.comision.total").value(9.60))
            .andExpect(jsonPath("$.comision.parteAccionesUd").value(9.60))
            .andExpect(jsonPath("$.pygRealizada.resultado").value(70.40));
        mvc.perform(comoInversionista(get("/fondos/movimientos/" + UUID.randomUUID())))
            .andExpect(status().isNotFound());

        mvc.perform(comoInversionista(get("/pyg")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.realizada").value(70.40));
        mvc.perform(comoInversionista(get("/pyg")).param("desde", "2030-01-01T00:00:00Z")
                .param("hasta", "2020-01-01T00:00:00Z"))
            .andExpect(status().isUnprocessableContent());
    }

    @Test
    void laVentaCanceladaDevuelveLasAccionesReservadas() throws Exception {
        depositar("1000");
        UUID compra = UUID.randomUUID();
        evento("OrdenEjecutada", compra, reservar(compra, "COMPRA", "KO", "5", "400"),
            ejecucion("COMPRA", "KO", "5", "70", "0"));
        UUID venta = UUID.randomUUID();
        String reserva = reservar(venta, "VENTA", "KO", "5", null);
        assertThat(libro.posicion(usuario, "KO").orElseThrow().libre()).isEqualByComparingTo("0");

        evento("OrdenCancelada", venta, reserva, Map.of("motivo", "USUARIO", "cantidadEjecutada", "0"));
        assertThat(libro.posicion(usuario, "KO").orElseThrow().libre()).isEqualByComparingTo("5");
    }

    // ------------------------------------------------------------------ portafolio y comisiones

    @Test
    void elPortafolioSeValorizaConElPrecioDeMs03() throws Exception {
        depositar("3000");
        UUID orden = UUID.randomUUID();
        evento("OrdenEjecutada", orden, reservar(orden, "COMPRA", "AAPL", "10", "2400"),
            ejecucion("COMPRA", "AAPL", "10", "200", "0"));
        when(precios.de(any())).thenReturn(Map.of("AAPL", new Precio(new BigDecimal("220"), false)));

        mvc.perform(comoInversionista(get("/portafolio")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.posiciones[0].ticker").value("AAPL"))
            .andExpect(jsonPath("$.posiciones[0].valorActual").value(2200.00))
            .andExpect(jsonPath("$.posiciones[0].pyg").value(200.00))
            .andExpect(jsonPath("$.posiciones[0].pygPct").value(10.00))
            .andExpect(jsonPath("$.pygNoRealizada").value(200.00))
            .andExpect(jsonPath("$.saldo.disponible").value(960.00));
        mvc.perform(comoInversionista(get("/portafolio/posiciones/aapl")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.precioActual").value(220.0));

        when(precios.de(any())).thenReturn(Map.of());
        mvc.perform(comoInversionista(get("/portafolio")))
            .andExpect(jsonPath("$.posiciones[0].precioActual").doesNotExist())
            .andExpect(jsonPath("$.valorActual").value(2000.00));
        mvc.perform(comoInversionista(get("/portafolio/posiciones/TSLA"))).andExpect(status().isNotFound());
    }

    @Test
    void laComisionEsDel2PorCientoYSeDivide60Y40ConComisionista() throws Exception {
        mvc.perform(post("/interno/comisiones/calcular").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mercadoCodigo\":\"NASDAQ\",\"base\":2284.1}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(45.68))
            .andExpect(jsonPath("$.parteAccionesUd").value(45.68))
            .andExpect(jsonPath("$.parteComisionista").value(0));
        mvc.perform(post("/interno/comisiones/calcular").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mercadoCodigo\":\"NASDAQ\",\"base\":1000,\"comisionistaId\":\"" + UUID.randomUUID()
                    + "\"}"))
            .andExpect(jsonPath("$.total").value(20.00))
            .andExpect(jsonPath("$.parteAccionesUd").value(12.00))
            .andExpect(jsonPath("$.parteComisionista").value(8.00));
    }

    @Test
    void soloUnAdministradorCambiaLosParametrosYRigenDesdeAhora() throws Exception {
        mvc.perform(comoInversionista(get("/admin/comisiones/parametros"))).andExpect(status().isForbidden());

        MockHttpServletRequestBuilder cambio = put("/admin/comisiones/parametros")
            .header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
            .header(UsuarioAutenticado.CABECERA_ROLES, "ADMINISTRADOR")
            .contentType(MediaType.APPLICATION_JSON);
        mvc.perform(cambio.content("{\"mercadoCodigo\":\"LSE\",\"porcentaje\":1.5,\"pctAccionesUd\":60}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pctAccionesUd").value(60));
        mvc.perform(post("/interno/comisiones/calcular").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mercadoCodigo\":\"LSE\",\"base\":1000}"))
            .andExpect(jsonPath("$.total").value(15.00));
        mvc.perform(put("/admin/comisiones/parametros").header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
                .header(UsuarioAutenticado.CABECERA_ROLES, "ADMINISTRADOR").contentType(MediaType.APPLICATION_JSON)
                .content("{\"porcentaje\":11}"))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(put("/admin/comisiones/parametros").header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
                .header(UsuarioAutenticado.CABECERA_ROLES, "ADMINISTRADOR").contentType(MediaType.APPLICATION_JSON)
                .content("{\"pctAccionesUd\":101}"))
            .andExpect(status().isUnprocessableContent());
        mvc.perform(get("/admin/comisiones/parametros").header(UsuarioAutenticado.CABECERA_ID, usuario.toString())
                .header(UsuarioAutenticado.CABECERA_ROLES, "ADMINISTRADOR"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.comisiones[?(@.mercadoCodigo == 'LSE')].porcentaje").value(1.5));
    }

    @Test
    void laDocumentacionIncluyeLasRutasNuevas() throws Exception {
        mvc.perform(get("/docs/openapi.json"))
            .andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("/interno/reservas")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("/portafolio")));
        mvc.perform(comoInversionista(get("/fondos/movimientos")).param("tipo", "OTRO"))
            .andExpect(status().isBadRequest());
    }
}
