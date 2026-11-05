package co.edu.udistrital.accionesud.portafolio.eventos;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.boot.amqp.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Un rechazo por contrato ({@link AmqpRejectAndDontRequeueException}) no se reintenta: va a la DLQ. */
@Configuration
public class RabbitConfig {

    @Bean
    RabbitListenerRetrySettingsCustomizer sinReintentarRechazos() {
        return ajustes -> ajustes.setExceptionPredicate(RabbitConfig::reintentable);
    }

    static boolean reintentable(Throwable error) {
        for (Throwable causa = error; causa != null; causa = causa.getCause()) {
            if (causa instanceof AmqpRejectAndDontRequeueException) {
                return false;
            }
        }
        return true;
    }
}
