package co.edu.udistrital.accionesud.portafolio.eventos;

import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable.EventoOutbox;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publica el outbox en el exchange {@code acciones.eventos} de {@code /critico} con
 * publisher confirms; las filas se marcan solo cuando inf02 confirmó el lote. Si inf02
 * está caído, los eventos esperan en db01.
 */
@Component
@ConditionalOnProperty(name = "ms06.outbox.habilitado", havingValue = "true", matchIfMissing = true)
public class PublicadorOutbox {

    public static final String EXCHANGE = "acciones.eventos";

    private static final Logger LOG = LoggerFactory.getLogger(PublicadorOutbox.class);

    private final LibroContable libro;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transaccion;
    private final JsonMapper json;
    private final Clock reloj;
    private final int lote;
    private final Duration espera;

    public PublicadorOutbox(LibroContable libro, RabbitTemplate rabbit, PlatformTransactionManager transacciones,
            JsonMapper json, Clock reloj, @Value("${ms06.outbox.lote:100}") int lote,
            @Value("${ms06.outbox.espera-confirmacion:5s}") Duration espera) {
        this.libro = libro;
        this.rabbit = rabbit;
        this.transaccion = new TransactionTemplate(transacciones);
        this.json = json;
        this.reloj = reloj;
        this.lote = lote;
        this.espera = espera;
    }

    @Scheduled(fixedDelayString = "${ms06.outbox.intervalo:500ms}")
    public void publicarPendientes() {
        try {
            Integer publicados = transaccion.execute(estado -> publicarLote());
            if (publicados != null && publicados > 0) {
                LOG.info("Outbox: {} eventos publicados en inf02", publicados);
            }
        } catch (AmqpException e) {
            LOG.warn("Outbox: inf02 no confirmó el lote; se reintenta: {}", e.getMessage());
        }
    }

    int publicarLote() {
        List<EventoOutbox> pendientes = libro.tomarPendientes(lote);
        if (pendientes.isEmpty()) {
            return 0;
        }
        rabbit.invoke(operaciones -> {
            for (EventoOutbox evento : pendientes) {
                operaciones.send(EXCHANGE, evento.tipo(), mensaje(evento));
            }
            operaciones.waitForConfirmsOrDie(espera.toMillis());
            return null;
        });
        libro.marcarPublicados(pendientes.stream().map(EventoOutbox::id).toList(), reloj.instant());
        return pendientes.size();
    }

    Message mensaje(EventoOutbox evento) {
        MessageProperties propiedades = new MessageProperties();
        propiedades.setMessageId(evento.id().toString());
        propiedades.setType(evento.tipo());
        propiedades.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        propiedades.setContentEncoding(StandardCharsets.UTF_8.name());
        propiedades.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        propiedades.setTimestamp(Date.from(evento.creadoEn()));
        propiedades.setAppId(Eventos.PRODUCTOR);
        JsonNode orden = json.readTree(evento.payload()).path("ordenId");
        if (orden.isString()) {
            propiedades.setCorrelationId(orden.stringValue());
        }
        return new Message(evento.payload().getBytes(StandardCharsets.UTF_8), propiedades);
    }
}
