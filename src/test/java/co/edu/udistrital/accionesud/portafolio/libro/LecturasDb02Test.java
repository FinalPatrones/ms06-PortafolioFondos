package co.edu.udistrital.accionesud.portafolio.libro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/** AUD-152 · Selección de db02 o del primario y pool de solo lectura, sin base de datos. */
class LecturasDb02Test {

    private static final String URL = "jdbc:postgresql://db02:5432/bd_portafolio";

    @Test
    void sinUrlLeeDelPrimarioYArrancaIgual() {
        LecturasDb02 vacia = new LecturasDb02(new PropiedadesDb02("", "ms06", "x", 4), mock(DataSource.class));
        LecturasDb02 nula = new LecturasDb02(new PropiedadesDb02(null, null, null, 0), mock(DataSource.class));

        assertThat(vacia.usaDb02()).isFalse();
        assertThat(nula.usaDb02()).isFalse();
        vacia.destroy();
        nula.destroy();
    }

    @Test
    void conUrlUsaSuPropioPoolYLoCierraAlApagar() {
        LecturasDb02 lecturas = new LecturasDb02(new PropiedadesDb02(URL, "ms06", "x", 4), mock(DataSource.class));

        assertThat(lecturas.usaDb02()).isTrue();
        lecturas.destroy();
    }

    @Test
    void elPoolEsDeSoloLecturaYPerezoso() {
        try (HikariDataSource pool = LecturasDb02.pool(new PropiedadesDb02(URL, "ms06", "x", 3))) {
            assertThat(pool.isReadOnly()).isTrue();
            assertThat(pool.getPoolName()).isEqualTo("ms06-db02");
            assertThat(pool.getJdbcUrl()).isEqualTo(URL);
            assertThat(pool.getUsername()).isEqualTo("ms06");
            assertThat(pool.getMaximumPoolSize()).isEqualTo(3);
            // Perezoso: construirlo no abre conexiones aunque db02 no exista.
            assertThat(pool.isRunning()).isFalse();
        }
    }

    @Test
    void unPoolSinTamanoValidoQuedaConUnaConexion() {
        try (HikariDataSource pool = LecturasDb02.pool(new PropiedadesDb02(URL, "ms06", "x", 0))) {
            assertThat(pool.getMaximumPoolSize()).isEqualTo(1);
        }
    }

    @Test
    void configuradaSoloConUrlNoVacia() {
        assertThat(new PropiedadesDb02(URL, null, null, 1).configurada()).isTrue();
        assertThat(new PropiedadesDb02("  ", null, null, 1).configurada()).isFalse();
        assertThat(new PropiedadesDb02(null, null, null, 1).configurada()).isFalse();
    }
}
