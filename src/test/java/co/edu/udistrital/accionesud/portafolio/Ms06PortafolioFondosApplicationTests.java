package co.edu.udistrital.accionesud.portafolio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class Ms06PortafolioFondosApplicationTests extends PruebaConPostgres {

    @Autowired
    private PropiedadesMs06 propiedades;

    @Test
    void arrancaConLaUrlDeMs01PorDefecto() {
        assertThat(propiedades.ms01().url()).isEqualTo("http://ms01:8080");
    }
}
