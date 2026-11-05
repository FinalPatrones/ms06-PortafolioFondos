package co.edu.udistrital.accionesud.portafolio.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Reloj (reemplazable en pruebas) y plantilla de transacciones. */
@Configuration
public class RelojConfig {

    @Bean
    Clock reloj() {
        return Clock.systemUTC();
    }

    @Bean
    TransactionTemplate transaccion(PlatformTransactionManager transacciones) {
        return new TransactionTemplate(transacciones);
    }
}
