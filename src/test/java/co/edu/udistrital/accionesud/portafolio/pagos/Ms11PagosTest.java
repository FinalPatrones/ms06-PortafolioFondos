package co.edu.udistrital.accionesud.portafolio.pagos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.EstadoDeposito;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class Ms11PagosTest {

    private static final String BASE = "http://ms11:3000";
    private static final UUID USUARIO = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID DEPOSITO = UUID.fromString("66666666-7777-4888-9999-aaaaaaaaaaaa");

    private MockRestServiceServer ms11;
    private Ms11Pagos pagos;

    @BeforeEach
    void preparar() {
        RestClient.Builder constructor = RestClient.builder().baseUrl(BASE);
        ms11 = MockRestServiceServer.bindTo(constructor).build();
        pagos = new Ms11Pagos(constructor.build());
    }

    @Test
    void elConstructorDeSpringUsaLaUrlYElTimeoutConfigurados() {
        Ms11Pagos real = new Ms11Pagos(RestClient.builder(), new PropiedadesMs06(null,
            new PropiedadesMs06.Ms11("http://127.0.0.1:9", Duration.ofMillis(200))));
        assertThatThrownBy(() -> real.reembolsable(USUARIO)).isInstanceOf(PagosNoDisponiblesException.class);
    }

    @Test
    void creaElCheckoutDelDeposito() {
        ms11.expect(requestTo(BASE + "/interno/pagos/depositos")).andExpect(method(HttpMethod.POST))
            .andExpect(content().json("{\"usuario_id\":\"" + USUARIO + "\",\"monto\":\"150.50\"}",
                JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"deposito_id\":\"" + DEPOSITO + "\",\"url\":\"https://checkout.stripe.com/x\"}"));
        assertThat(pagos.crearCheckout(USUARIO, new BigDecimal("150.50")))
            .isEqualTo(new PasarelaPagos.CheckoutDeposito(DEPOSITO, "https://checkout.stripe.com/x"));
    }

    @Test
    void unErrorDeMs11OStripeEsPagosNoDisponibles() {
        ms11.expect(requestTo(BASE + "/interno/pagos/depositos")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> pagos.crearCheckout(USUARIO, BigDecimal.TEN))
            .isInstanceOf(PagosNoDisponiblesException.class);
        ms11.reset();
        ms11.expect(requestTo(BASE + "/interno/pagos/depositos"))
            .andRespond(withSuccess("{\"url\":\"x\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> pagos.crearCheckout(USUARIO, BigDecimal.TEN))
            .isInstanceOf(PagosNoDisponiblesException.class);
    }

    @Test
    void consultaElEstadoDeUnDeposito() {
        String url = BASE + "/interno/pagos/depositos/" + DEPOSITO + "?usuario_id=" + USUARIO;
        ms11.expect(requestTo(url)).andRespond(withSuccess(
            "{\"estado\":\"fallido\",\"monto\":20.0,\"motivo_fallo\":\"card_declined\"}", MediaType.APPLICATION_JSON));
        assertThat(pagos.consultar(USUARIO, DEPOSITO))
            .isEqualTo(new EstadoDeposito(DEPOSITO, "fallido", new BigDecimal("20.0"), "card_declined"));

        ms11.reset();
        ms11.expect(requestTo(url)).andRespond(withSuccess("{\"estado\":\"pagado\",\"monto\":20}",
            MediaType.APPLICATION_JSON));
        assertThat(pagos.consultar(USUARIO, DEPOSITO).motivoFallo()).isNull();

        ms11.reset();
        ms11.expect(requestTo(url)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> pagos.consultar(USUARIO, DEPOSITO)).isInstanceOf(OperacionRechazadaException.class);

        ms11.reset();
        ms11.expect(requestTo(url)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> pagos.consultar(USUARIO, DEPOSITO)).isInstanceOf(PagosNoDisponiblesException.class);

        ms11.reset();
        ms11.expect(requestTo(url)).andRespond(withException(new IOException("sin red")));
        assertThatThrownBy(() -> pagos.consultar(USUARIO, DEPOSITO)).isInstanceOf(PagosNoDisponiblesException.class);
    }

    @Test
    void reembolsableYReembolso() {
        ms11.expect(requestTo(BASE + "/interno/pagos/reembolsable?usuario_id=" + USUARIO))
            .andRespond(withSuccess("{\"reembolsable\":70.5}", MediaType.APPLICATION_JSON));
        assertThat(pagos.reembolsable(USUARIO)).isEqualByComparingTo("70.5");

        ms11.reset();
        UUID movimiento = UUID.randomUUID();
        ms11.expect(requestTo(BASE + "/interno/pagos/reembolsos")).andExpect(method(HttpMethod.POST))
            .andExpect(content().json("{\"usuario_id\":\"" + USUARIO + "\",\"movimiento_id\":\"" + movimiento
                + "\",\"monto\":\"40\"}", JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"reembolsado\":30.0,\"reembolsos\":[]}"));
        assertThat(pagos.reembolsar(USUARIO, movimiento, new BigDecimal("40"))).isEqualByComparingTo("30");
    }

    @Test
    void unReembolsoRechazadoOFallidoNoSeConfundeConUnoHecho() {
        UUID movimiento = UUID.randomUUID();
        ms11.expect(requestTo(BASE + "/interno/pagos/reembolsos")).andRespond(withStatus(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> pagos.reembolsar(USUARIO, movimiento, BigDecimal.ONE))
            .isInstanceOf(ReembolsoRechazadoException.class);
        ms11.reset();
        ms11.expect(requestTo(BASE + "/interno/pagos/reembolsos")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> pagos.reembolsar(USUARIO, movimiento, BigDecimal.ONE))
            .isInstanceOf(PagosNoDisponiblesException.class);
        ms11.reset();
        ms11.expect(requestTo(BASE + "/interno/pagos/reembolsos")).andRespond(withException(new IOException("x")));
        assertThatThrownBy(() -> pagos.reembolsar(USUARIO, movimiento, BigDecimal.ONE))
            .isInstanceOf(PagosNoDisponiblesException.class);
    }

    @Test
    void devuelveUnDeposito() {
        ms11.expect(requestTo(BASE + "/interno/pagos/depositos/" + DEPOSITO + "/devolucion"))
            .andExpect(content().json("{\"usuario_id\":\"" + USUARIO + "\",\"motivo\":\"RECHAZO_CUSTODIO\"}",
                JsonCompareMode.STRICT))
            .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        pagos.devolverDeposito(USUARIO, DEPOSITO, null);
        ms11.verify();
    }
}
