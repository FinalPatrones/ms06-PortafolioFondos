package co.edu.udistrital.accionesud.portafolio.libro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.dominio.PygRealizada;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * AUD-152 · Lo que escribe el libro en el primario se lee por el pool de db02 (aquí la
 * misma base, como la db02 lógica de la VPS), y ese pool no puede escribir.
 */
@SpringBootTest
class LecturasDb02IntegracionTest extends PruebaConPostgres {

    private static final Instant AHORA = Instant.parse("2026-11-06T15:00:00Z");

    @Autowired
    private LecturasDb02 lecturas;

    @Autowired
    private LibroContable libro;

    @Autowired
    private PropiedadesDb02 propiedades;

    @MockitoBean
    private Precios precios;

    private UUID usuario;

    @BeforeEach
    void cuentaConPosiciones() {
        usuario = UUID.randomUUID();
        libro.cuentaParaActualizar(usuario, AHORA);
        libro.guardar(new Posicion(usuario, "MSFT", "NASDAQ", BigDecimal.valueOf(2), BigDecimal.ZERO,
            new BigDecimal("410.0000"), AHORA));
        libro.guardar(new Posicion(usuario, "AAPL", "NASDAQ", new BigDecimal("5"), BigDecimal.ONE,
            new BigDecimal("228.4100"), AHORA));
        libro.guardar(new Posicion(usuario, "KO", "NYSE", BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("60.0000"), AHORA));
    }

    private Movimiento movimiento(TipoMovimiento tipo, String monto, Instant cuando) {
        Movimiento m = new Movimiento(UUID.randomUUID(), usuario, tipo, null, null, new BigDecimal(monto), null,
            null, null, null, cuando);
        libro.insertar(m);
        return m;
    }

    @Test
    void lasLecturasVanPorElPoolDeDb02() {
        assertThat(lecturas.usaDb02()).isTrue();
    }

    @Test
    void posicionesAbiertasOrdenadasPorTicker() {
        assertThat(lecturas.posiciones(usuario)).extracting(Posicion::ticker).containsExactly("AAPL", "MSFT");
        assertThat(lecturas.posicion(usuario, "AAPL").orElseThrow().libre()).isEqualByComparingTo("4");
        assertThat(lecturas.posicion(usuario, "KO")).isEmpty();
        assertThat(lecturas.posicion(usuario, "TSLA")).isEmpty();
    }

    @Test
    void movimientosFiltradosYPaginadosDelMasReciente() {
        movimiento(TipoMovimiento.DEPOSITO, "1000.00", AHORA.minusSeconds(300));
        Movimiento retiro = movimiento(TipoMovimiento.RETIRO, "-200.00", AHORA.minusSeconds(200));
        Movimiento ultimo = movimiento(TipoMovimiento.DEPOSITO, "50.00", AHORA.minusSeconds(100));

        assertThat(lecturas.movimientos(usuario, null, null, null, null, 10, 0)).extracting(Movimiento::id)
            .first().isEqualTo(ultimo.id());
        assertThat(lecturas.movimientos(usuario, TipoMovimiento.RETIRO, null, null, null, 10, 0))
            .extracting(Movimiento::id).containsExactly(retiro.id());
        assertThat(lecturas.movimientos(usuario, null, null, AHORA.minusSeconds(250), AHORA.minusSeconds(150), 10, 0))
            .extracting(Movimiento::id).containsExactly(retiro.id());
        assertThat(lecturas.movimientos(usuario, null, null, null, null, 2, 2)).hasSize(1);
    }

    @Test
    void movimientosDeUnTicker() {
        Movimiento compra = new Movimiento(UUID.randomUUID(), usuario, TipoMovimiento.COMPRA, null, null,
            new BigDecimal("-750.00"), "AAPL", new BigDecimal("3"), new BigDecimal("250"), null, AHORA);
        libro.insertar(compra);
        libro.insertar(new Movimiento(UUID.randomUUID(), usuario, TipoMovimiento.COMPRA, null, null,
            new BigDecimal("-90.00"), "KO", BigDecimal.ONE, new BigDecimal("90"), null, AHORA));

        assertThat(lecturas.movimientos(usuario, TipoMovimiento.COMPRA, "AAPL", null, null, 10, 0))
            .extracting(Movimiento::id).containsExactly(compra.id());
    }

    @Test
    void pygRealizadaDelPeriodo() {
        Movimiento venta = movimiento(TipoMovimiento.VENTA, "300.00", AHORA);
        libro.insertarPyg(venta.id(), new PygRealizada(new BigDecimal("250.00"), new BigDecimal("300.00"),
            new BigDecimal("50.00")));

        assertThat(lecturas.pygRealizada(usuario, AHORA.minusSeconds(60), AHORA.plusSeconds(60)))
            .isEqualByComparingTo("50.00");
        assertThat(lecturas.pygRealizada(usuario, AHORA.plusSeconds(60), AHORA.plusSeconds(120)))
            .isEqualByComparingTo("0");
    }

    @Test
    void elPoolDeDb02NoPuedeEscribir() {
        try (HikariDataSource pool = LecturasDb02.pool(propiedades)) {
            JdbcClient db02 = JdbcClient.create(pool);
            assertThat(db02.sql("SELECT count(*) FROM posicion WHERE usuario_id = :u").param("u", usuario)
                .query(Long.class).single()).isEqualTo(3L);
            assertThatThrownBy(() -> db02.sql("DELETE FROM posicion WHERE usuario_id = :u").param("u", usuario)
                .update()).hasMessageContaining("read-only");
        }
    }
}
