package co.edu.udistrital.accionesud.portafolio.eventos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable.EventoOutbox;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio;
import co.edu.udistrital.accionesud.portafolio.servicio.LiquidacionServicio.Resultado;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class EventosTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-05T15:00:00Z"), ZoneOffset.UTC);

    @Test
    void elSobreEsPlanoYVaAlOutbox() {
        LibroContable libro = mock(LibroContable.class);
        UUID id = new Eventos(libro, json).publicar("SaldoActualizado", "CuentaSaldo", UUID.randomUUID(),
            java.util.Map.of("disponible", "10.00"), reloj.instant());

        var captor = org.mockito.ArgumentCaptor.forClass(EventoOutbox.class);
        verify(libro).insertarOutbox(captor.capture());
        var cuerpo = json.readTree(captor.getValue().payload());
        assertThat(cuerpo.path("eventId").stringValue()).isEqualTo(id.toString());
        assertThat(cuerpo.path("productor").stringValue()).isEqualTo("ms06");
        assertThat(cuerpo.path("disponible").stringValue()).isEqualTo("10.00");
    }

    @Test
    void elPublicadorEnviaConConfirmacionYMarcaElLote() {
        LibroContable libro = mock(LibroContable.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        RabbitOperations operaciones = mock(RabbitOperations.class);
        when(rabbit.invoke(any())).thenAnswer(i -> {
            RabbitOperations.OperationsCallback<?> c = i.getArgument(0);
            return c.doInRabbit(operaciones);
        });
        UUID orden = UUID.randomUUID();
        EventoOutbox evento = new EventoOutbox(UUID.randomUUID(), "Movimiento", UUID.randomUUID(),
            "ComisionLiquidada", "{\"ordenId\":\"" + orden + "\"}", reloj.instant());
        when(libro.tomarPendientes(100)).thenReturn(List.of(evento)).thenReturn(List.of());
        PublicadorOutbox publicador = new PublicadorOutbox(libro, rabbit, mock(PlatformTransactionManager.class),
            json, reloj, 100, Duration.ofSeconds(5));

        assertThat(publicador.publicarLote()).isEqualTo(1);
        var captor = org.mockito.ArgumentCaptor.forClass(Message.class);
        verify(operaciones).send(eq(PublicadorOutbox.EXCHANGE), eq("ComisionLiquidada"), captor.capture());
        assertThat(captor.getValue().getMessageProperties().getCorrelationId()).isEqualTo(orden.toString());
        assertThat(captor.getValue().getMessageProperties().getMessageId()).isEqualTo(evento.id().toString());
        verify(operaciones).waitForConfirmsOrDie(anyLong());
        verify(libro).marcarPublicados(List.of(evento.id()), reloj.instant());
        assertThat(publicador.publicarLote()).isZero();
    }

    @Test
    void sinConfirmacionDeInf02NoSeMarcaNada() {
        LibroContable libro = mock(LibroContable.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        when(libro.tomarPendientes(100)).thenReturn(List.of(new EventoOutbox(UUID.randomUUID(), "x",
            UUID.randomUUID(), "SaldoActualizado", "{}", reloj.instant())));
        when(rabbit.invoke(any())).thenThrow(new org.springframework.amqp.AmqpIOException(new java.io.IOException()));
        PublicadorOutbox publicador = new PublicadorOutbox(libro, rabbit, mock(PlatformTransactionManager.class),
            json, reloj, 100, Duration.ofSeconds(5));
        publicador.publicarPendientes();
        verify(libro, never()).marcarPublicados(anyList(), any());
    }

    @Test
    void elConsumidorMandaALaDlqLoQueNoCumpleElContrato() {
        LiquidacionServicio liquidacion = mock(LiquidacionServicio.class);
        ConsumidorEventos consumidor = new ConsumidorEventos(liquidacion, json);

        assertThatThrownBy(() -> consumidor.recibir(mensaje("no es json")))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> consumidor.recibir(mensaje("{\"tipo\":\"OrdenEjecutada\"}")))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);

        when(liquidacion.procesar(any())).thenReturn(Resultado.APLICADO);
        consumidor.recibir(mensaje("{\"eventId\":\"" + UUID.randomUUID() + "\",\"tipo\":\"OrdenRechazada\"}"));
        verify(liquidacion).procesar(any());
        assertThat(RabbitConfig.reintentable(new RuntimeException(new AmqpRejectAndDontRequeueException("x"))))
            .isFalse();
        assertThat(RabbitConfig.reintentable(new IllegalStateException())).isTrue();
    }

    @Test
    void losDecimalesSeLeenComoTextoONumero() {
        EventoRecibido e = EventoRecibido.de(json.readTree("{\"eventId\":\"" + UUID.randomUUID()
            + "\",\"tipo\":\"X\",\"a\":\"228.41\",\"b\":3,\"c\":\"abc\",\"d\":true}"));
        assertThat(e.decimal("a")).isEqualByComparingTo("228.41");
        assertThat(e.decimal("b")).isEqualByComparingTo("3");
        assertThatThrownBy(() -> e.decimal("c")).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> e.decimal("d")).isInstanceOf(EventoInvalidoException.class);
        assertThat(e.uuidOpcional("z")).isNull();
        assertThatThrownBy(() -> e.uuid("a")).isInstanceOf(EventoInvalidoException.class);
        assertThatThrownBy(() -> EventoRecibido.de(json.readTree("[1]"))).isInstanceOf(EventoInvalidoException.class);
    }

    private static Message mensaje(String cuerpo) {
        return new Message(cuerpo.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
