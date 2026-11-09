package co.edu.udistrital.accionesud.portafolio.eventos;

import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumidor de {@code ms06.eventos} en {@code /critico} (la declara inf05 con sus bindings:
 * OrdenEjecutada, OrdenEjecucionParcial, OrdenRechazada, OrdenCancelada y TransferenciaRechazada). Un mensaje que
 * no cumple el contrato va directo a la DLQ; un error de db01 se reintenta y luego también.
 */
@Component
public class ConsumidorEventos {

    private static final Logger LOG = LoggerFactory.getLogger(ConsumidorEventos.class);

    private final LiquidacionServicio liquidacion;
    private final JsonMapper json;

    public ConsumidorEventos(LiquidacionServicio liquidacion, JsonMapper json) {
        this.liquidacion = liquidacion;
        this.json = json;
    }

    @RabbitListener(queues = "${ms06.eventos.cola:ms06.eventos}", autoStartup = "${ms06.eventos.consumir:true}")
    public void recibir(Message mensaje) {
        try {
            EventoRecibido evento = EventoRecibido.de(json.readTree(mensaje.getBody()));
            LOG.info("Evento {} {}: {}", evento.tipo(), evento.eventId(), liquidacion.procesar(evento));
        } catch (JacksonException | EventoInvalidoException e) {
            LOG.warn("Evento descartado a la DLQ (message_id={}): {}",
                mensaje.getMessageProperties().getMessageId(), e.getMessage());
            throw new AmqpRejectAndDontRequeueException("Evento inválido", e);
        }
    }
}
