package co.edu.udistrital.accionesud.portafolio;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Un PostgreSQL 17 real para todas las pruebas que levantan el contexto: el libro usa
 * {@code FOR UPDATE}, {@code JSONB}, {@code NUMERIC} y triggers que H2 no reproduce. Se
 * arranca una vez y lo comparten todas las clases (el contexto de Spring se reutiliza).
 */
@SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
public abstract class PruebaConPostgres {

    @SuppressWarnings("resource")
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
        .withDatabaseName("bd_portafolio").withUsername("ms06").withPassword("ms06");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void conexion(DynamicPropertyRegistry registro) {
        registro.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registro.add("spring.datasource.username", POSTGRES::getUsername);
        registro.add("spring.datasource.password", POSTGRES::getPassword);
    }
}
