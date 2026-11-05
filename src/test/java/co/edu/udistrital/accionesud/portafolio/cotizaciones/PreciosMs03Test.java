package co.edu.udistrital.accionesud.portafolio.cotizaciones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class PreciosMs03Test {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valores = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @Test
    void leeDeDb04YPideAMs03LoQueFalta() {
        when(redis.opsForValue()).thenReturn(valores);
        when(valores.multiGet(anyCollection())).thenReturn(Arrays.asList(
            "{\"ticker\":\"AAPL\",\"ultimoPrecio\":\"227.48\",\"desactualizado\":false}", null));
        RestClient.Builder constructor = RestClient.builder().baseUrl("http://ms03:8080");
        MockRestServiceServer ms03 = MockRestServiceServer.bindTo(constructor).build();
        ms03.expect(requestTo("http://ms03:8080/cotizaciones?tickers=MSFT")).andRespond(withSuccess(
            "{\"cotizaciones\":[{\"ticker\":\"MSFT\",\"ultimoPrecio\":431.15,\"desactualizado\":true}]}",
            MediaType.APPLICATION_JSON));

        var precios = new PreciosMs03(redis, constructor.build(), JsonMapper.builder().build())
            .de(List.of("AAPL", "MSFT"));

        assertThat(precios.get("AAPL").valor()).isEqualByComparingTo("227.48");
        assertThat(precios.get("MSFT").desactualizado()).isTrue();
        ms03.verify();
    }

    @Test
    void siDb04YMs03FallanNoHayPreciosPeroTampocoError() {
        when(redis.opsForValue()).thenThrow(new IllegalStateException("db04 caído"));
        RestClient.Builder constructor = RestClient.builder().baseUrl("http://ms03:8080");
        MockRestServiceServer ms03 = MockRestServiceServer.bindTo(constructor).build();
        ms03.expect(requestTo("http://ms03:8080/cotizaciones?tickers=AAPL")).andRespond(withServerError());

        var fuente = new PreciosMs03(redis, constructor.build(), JsonMapper.builder().build());
        assertThat(fuente.de(List.of("AAPL"))).isEmpty();
        assertThat(fuente.de(List.of())).isEmpty();
    }
}
