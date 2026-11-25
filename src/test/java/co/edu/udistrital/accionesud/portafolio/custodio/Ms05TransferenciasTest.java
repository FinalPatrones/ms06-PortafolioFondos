package co.edu.udistrital.accionesud.portafolio.custodio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.EstadoTransferencia;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class Ms05TransferenciasTest {

    private static final String BASE = "http://ms05:8000";
    private static final UUID DEPOSITO = UUID.fromString("11111111-2222-4333-8444-555555555555");
    private static final UUID RETIRO = UUID.fromString("66666666-7777-4888-9999-aaaaaaaaaaaa");

    private MockRestServiceServer ms05;
    private Ms05Transferencias custodio;

    @BeforeEach
    void preparar() {
        RestClient.Builder constructor = RestClient.builder().baseUrl(BASE);
        ms05 = MockRestServiceServer.bindTo(constructor).build();
        custodio = new Ms05Transferencias(constructor.build());
    }

    @Test
    void consultaVariosMovimientosEnUnaSolaPeticion() {
        ms05.expect(requestTo(BASE + "/interno/transferencias?movimiento_id=" + DEPOSITO + "&movimiento_id=" + RETIRO))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("{\"transferencias\":[{\"movimientoId\":\"" + DEPOSITO
                + "\",\"operacion\":\"DEPOSITO\",\"estado\":\"ENVIADA\",\"estadoBroker\":\"QUEUED\","
                + "\"monto\":\"100.00\"},"
                + "{\"movimientoId\":\"" + RETIRO + "\",\"estado\":\"COMPLETADA\"}]}", MediaType.APPLICATION_JSON));

        Map<UUID, EstadoTransferencia> estados = custodio.estados(List.of(DEPOSITO, RETIRO));

        assertThat(estados.get(DEPOSITO).estado()).isEqualTo("ENVIADA");
        assertThat(estados.get(DEPOSITO).liquidada()).isFalse();
        assertThat(estados.get(RETIRO).liquidada()).isTrue();
        ms05.verify();
    }

    @Test
    void preguntaCuantoDejaRetirarAlpaca() {
        UUID usuario = UUID.randomUUID();
        String url = BASE + "/interno/cuentas/" + usuario + "/retirable";
        ms05.expect(requestTo(url)).andRespond(withSuccess(
            "{\"cashWithdrawable\":\"0\",\"liberaEn\":\"2026-11-25T14:30:00+00:00\"}", MediaType.APPLICATION_JSON));
        Custodio.RetirableCustodio r = custodio.retirable(usuario);
        assertThat(r.efectivo()).isEqualByComparingTo("0");
        assertThat(r.liberaEn()).isEqualTo(Instant.parse("2026-11-25T14:30:00Z"));

        ms05.reset();
        ms05.expect(requestTo(url)).andRespond(withSuccess(
            "{\"cashWithdrawable\":null,\"liberaEn\":null}", MediaType.APPLICATION_JSON));
        assertThat(custodio.retirable(usuario).efectivo()).isNull();

        ms05.reset();
        ms05.expect(requestTo(url)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> custodio.retirable(usuario)).isInstanceOf(CustodioNoDisponibleException.class);
    }

    @Test
    void sinMovimientosNoLlamaAMs05() {
        assertThat(custodio.estados(List.of())).isEmpty();
        ms05.verify();
    }

    @Test
    void unaFallaDeMs05EsCustodioNoDisponible() {
        String url = BASE + "/interno/transferencias?movimiento_id=" + DEPOSITO;
        ms05.expect(requestTo(url)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> custodio.estados(List.of(DEPOSITO)))
            .isInstanceOf(CustodioNoDisponibleException.class);
        ms05.reset();
        ms05.expect(requestTo(url)).andRespond(withException(new IOException("sin red")));
        assertThatThrownBy(() -> custodio.estados(List.of(DEPOSITO)))
            .isInstanceOf(CustodioNoDisponibleException.class);
        ms05.reset();
        ms05.expect(requestTo(url)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> custodio.estados(List.of(DEPOSITO)))
            .isInstanceOf(CustodioNoDisponibleException.class);
    }

    @Test
    void elConstructorDeSpringUsaLaUrlYElTimeoutConfigurados() {
        Ms05Transferencias real = new Ms05Transferencias(RestClient.builder(), new PropiedadesMs06(null,
            new PropiedadesMs06.Ms05("http://127.0.0.1:9", Duration.ofMillis(200)), null));
        assertThatThrownBy(() -> real.estados(List.of(DEPOSITO))).isInstanceOf(CustodioNoDisponibleException.class);
    }
}
