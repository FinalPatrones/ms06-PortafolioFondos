package co.edu.udistrital.accionesud.portafolio.cotizaciones;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lee {@code cot:{ticker}} de db04 (lo escribe ms03) con un solo MGET. Lo que no esté en
 * la caché se pide a ms03 ({@code GET /cotizaciones?tickers=}), que la vuelve a llenar.
 * Si ms03 o db04 fallan, el portafolio se muestra sin valorizar en vez de fallar.
 */
@Component
public class PreciosMs03 implements Precios {

    private static final Logger LOG = LoggerFactory.getLogger(PreciosMs03.class);

    private final StringRedisTemplate redis;
    private final RestClient ms03;
    private final JsonMapper json;

    @Autowired
    public PreciosMs03(StringRedisTemplate redis, RestClient.Builder constructor, JsonMapper json,
            @Value("${ms06.ms03.url:http://ms03:8080}") String url) {
        this(redis, constructor.baseUrl(url).requestFactory(fabrica()).build(), json);
    }

    PreciosMs03(StringRedisTemplate redis, RestClient ms03, JsonMapper json) {
        this.redis = redis;
        this.ms03 = ms03;
        this.json = json;
    }

    private static SimpleClientHttpRequestFactory fabrica() {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(2000);
        fabrica.setReadTimeout(4000);
        return fabrica;
    }

    @Override
    public Map<String, Precio> de(Collection<String> tickers) {
        Map<String, Precio> precios = new HashMap<>();
        if (tickers.isEmpty()) {
            return precios;
        }
        List<String> lista = List.copyOf(tickers);
        try {
            List<String> valores = redis.opsForValue().multiGet(lista.stream().map(t -> "cot:" + t).toList());
            for (int i = 0; valores != null && i < lista.size(); i++) {
                agregar(precios, valores.get(i) == null ? null : json.readTree(valores.get(i)));
            }
        } catch (RuntimeException e) {
            LOG.warn("No se pudo leer db04: {}", e.getMessage());
        }
        List<String> faltan = new ArrayList<>(lista);
        faltan.removeAll(precios.keySet());
        if (!faltan.isEmpty()) {
            pedirAMs03(faltan, precios);
        }
        return precios;
    }

    private void pedirAMs03(List<String> tickers, Map<String, Precio> precios) {
        try {
            String cuerpo = ms03.get().uri("/cotizaciones?tickers={t}", String.join(",", tickers))
                .retrieve().body(String.class);
            for (JsonNode c : json.readTree(cuerpo).path("cotizaciones")) {
                agregar(precios, c);
            }
        } catch (RuntimeException e) {
            LOG.warn("ms03 no entregó cotizaciones para {}: {}", tickers, e.getMessage());
        }
    }

    private static void agregar(Map<String, Precio> precios, JsonNode c) {
        if (c == null || !c.path("ticker").isString()) {
            return;
        }
        JsonNode precio = c.path("ultimoPrecio");
        String texto = precio.isNumber() ? precio.decimalValue().toPlainString() : precio.asString("");
        if (texto.isBlank()) {
            return;
        }
        try {
            precios.put(c.path("ticker").stringValue(),
                new Precio(new BigDecimal(texto), c.path("desactualizado").asBoolean(false)));
        } catch (NumberFormatException e) {
            LOG.debug("Precio ilegible de {}: {}", c.path("ticker").stringValue(), e.getMessage());
        }
    }
}
