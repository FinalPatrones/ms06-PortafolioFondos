package co.edu.udistrital.accionesud.portafolio.eventos;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Activa el publicador periódico del outbox ({@code MS06_OUTBOX_HABILITADO=false} lo apaga). */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ms06.outbox.habilitado", havingValue = "true", matchIfMissing = true)
public class ProgramacionConfig {
}
