package co.edu.udistrital.accionesud.portafolio.otp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import co.edu.udistrital.accionesud.portafolio.PropiedadesMs06;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class Ms01SegundoFactorTest {

    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String BASE = "http://ms01:8080/interno/usuarios/" + ID + "/otp";
    private static final BigDecimal MONTO = new BigDecimal("150.5");

    private MockRestServiceServer ms01;
    private Ms01SegundoFactor segundoFactor;

    @BeforeEach
    void preparar() {
        RestClient.Builder constructor = RestClient.builder().baseUrl("http://ms01:8080");
        ms01 = MockRestServiceServer.bindTo(constructor).build();
        segundoFactor = new Ms01SegundoFactor(constructor.build());
    }

    @Test
    void elConstructorDeSpringUsaLaUrlYElTimeoutConfigurados() {
        Ms01SegundoFactor real = new Ms01SegundoFactor(RestClient.builder(),
            new PropiedadesMs06(new PropiedadesMs06.Ms01("http://127.0.0.1:9", Duration.ofMillis(200)), null, null));

        assertThatThrownBy(() -> real.solicitar(ID, OperacionFondos.RETIRO, MONTO))
            .isInstanceOf(IdentidadNoDisponibleException.class);
    }

    private static String problema(int estado, String detalle, String extra) {
        return "{\"type\":\"about:blank\",\"status\":" + estado + ",\"detail\":\"" + detalle + "\"" + extra + "}";
    }

    @Test
    void laReferenciaAtaElCodigoAlMontoConDosDecimales() {
        assertThat(SegundoFactor.referencia(new BigDecimal("150.5"))).isEqualTo("USD:150.50");
        assertThat(SegundoFactor.referencia(new BigDecimal("1E+3"))).isEqualTo("USD:1000.00");
        assertThatThrownBy(() -> SegundoFactor.referencia(new BigDecimal("1.005")))
            .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void solicitarEnviaLaOperacionYLaReferenciaYDevuelveElDesafio() {
        ms01.expect(requestTo(BASE)).andExpect(method(HttpMethod.POST))
            .andExpect(content().json("{\"operacion\":\"RETIRO\",\"referencia\":\"USD:150.50\"}",
                JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"canal\":\"correo\",\"destino\":\"an***@ejemplo.com\",\"expiraEn\":300}"));

        DesafioOtp desafio = segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO);

        assertThat(desafio).isEqualTo(new DesafioOtp("correo", "an***@ejemplo.com", 300));
        ms01.verify();
    }

    @Test
    void verificarEnviaElCodigoYAceptaEl204() {
        ms01.expect(requestTo(BASE + "/verificar"))
            .andExpect(content().json(
                "{\"operacion\":\"DEPOSITO\",\"referencia\":\"USD:150.50\",\"codigo\":\"123456\"}",
                JsonCompareMode.STRICT))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));

        segundoFactor.verificar(ID, OperacionFondos.DEPOSITO, MONTO, "123456");

        ms01.verify();
    }

    @Test
    void unCodigoIncorrectoTraeLosIntentosRestantes() {
        ms01.expect(requestTo(BASE + "/verificar")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problema(401, "Código incorrecto", ",\"intentosRestantes\":2")));

        assertThatThrownBy(() -> segundoFactor.verificar(ID, OperacionFondos.RETIRO, MONTO, "000000"))
            .isInstanceOfSatisfying(OtpRechazadoException.class, e -> {
                assertThat(e.getEstado()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(e.getIntentosRestantes()).isEqualTo(2);
                assertThat(e.getMessage()).isEqualTo("Código incorrecto");
            });
    }

    @Test
    void unCodigoVencidoNoTraeIntentosYUnCuerpoIlegibleUsaElMensajePorDefecto() {
        ms01.expect(requestTo(BASE + "/verificar")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problema(401, "El código venció o ya se usó; solicite uno nuevo", "")));
        ms01.expect(requestTo(BASE + "/verificar")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
            .contentType(MediaType.TEXT_PLAIN).body("no es json"));

        assertThatThrownBy(() -> segundoFactor.verificar(ID, OperacionFondos.RETIRO, MONTO, "123456"))
            .isInstanceOfSatisfying(OtpRechazadoException.class, e -> {
                assertThat(e.getIntentosRestantes()).isNull();
                assertThat(e.getMessage()).contains("venció");
            });
        assertThatThrownBy(() -> segundoFactor.verificar(ID, OperacionFondos.RETIRO, MONTO, "123456"))
            .isInstanceOfSatisfying(OtpRechazadoException.class,
                e -> assertThat(e.getMessage()).isEqualTo("Código incorrecto o vencido"));
    }

    @Test
    void laEsperaEntreEnviosConservaElRetryAfter() {
        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.set(HttpHeaders.RETRY_AFTER, "42");
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(cabeceras)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problema(429, "Espere antes de pedir otro código", ",\"reintentarEn\":42")));
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO))
            .isInstanceOfSatisfying(OtpRechazadoException.class, e -> {
                assertThat(e.getEstado()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(e.getReintentarEn()).isEqualTo(Duration.ofSeconds(42));
            });
        assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO))
            .isInstanceOfSatisfying(OtpRechazadoException.class, e -> {
                assertThat(e.getReintentarEn()).isNull();
                assertThat(e.getMessage()).contains("Demasiados intentos");
            });
    }

    @Test
    void unRetryAfterQueNoEsUnNumeroSeIgnora() {
        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.set(HttpHeaders.RETRY_AFTER, "mañana");
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(cabeceras));

        assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO))
            .isInstanceOfSatisfying(OtpRechazadoException.class, e -> assertThat(e.getReintentarEn()).isNull());
    }

    @Test
    void unaCuentaQueNoOperaOInexistenteEs403() {
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.DEPOSITO, MONTO))
                .isInstanceOfSatisfying(OtpRechazadoException.class,
                    e -> assertThat(e.getEstado()).isEqualTo(HttpStatus.FORBIDDEN));
        }
    }

    @Test
    void lasFallasDeMs01OMs08Son503() {
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        ms01.expect(requestTo(BASE)).andRespond(withStatus(HttpStatus.valueOf(500)));
        ms01.expect(requestTo(BASE + "/verificar")).andRespond(withException(new IOException("rechazada")));
        ms01.expect(requestTo(BASE)).andRespond(withSuccess());

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO))
                .isInstanceOf(IdentidadNoDisponibleException.class);
        }
        assertThatThrownBy(() -> segundoFactor.verificar(ID, OperacionFondos.RETIRO, MONTO, "123456"))
            .isInstanceOf(IdentidadNoDisponibleException.class);
        assertThat(segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO)).isNull();
    }

    @Test
    void unEstadoDesconocidoEs503() {
        ms01.expect(requestTo(BASE)).andRespond(withStatus(org.springframework.http.HttpStatusCode.valueOf(599)));

        assertThatThrownBy(() -> segundoFactor.solicitar(ID, OperacionFondos.RETIRO, MONTO))
            .isInstanceOf(IdentidadNoDisponibleException.class);
    }
}
