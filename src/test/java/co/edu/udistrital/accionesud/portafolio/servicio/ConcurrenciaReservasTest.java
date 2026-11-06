package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;

import co.edu.udistrital.accionesud.portafolio.PruebaConPostgres;
import co.edu.udistrital.accionesud.portafolio.dominio.Lado;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.servicio.ReservasServicio.SolicitudReserva;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * AUD-222 · Ventas (y compras) concurrentes: varias órdenes llegan a la vez por el mismo
 * saldo o las mismas acciones. El bloqueo {@code SELECT ... FOR UPDATE} de ms06 debe
 * dejar pasar solo las que caben; nunca se reserva de más.
 */
@SpringBootTest
class ConcurrenciaReservasTest extends PruebaConPostgres {

    private static final int HILOS = 8;

    @Autowired
    private ReservasServicio reservas;

    @Autowired
    private LibroContable libro;

    @Autowired
    private JdbcClient jdbc;

    private UUID usuarioCon(String disponible, String acciones) {
        UUID usuario = UUID.randomUUID();
        jdbc.sql("INSERT INTO cuenta_saldo (usuario_id, disponible, actualizada_en) VALUES (:u, :d, now())")
            .param("u", usuario).param("d", new BigDecimal(disponible)).update();
        jdbc.sql("""
            INSERT INTO posicion (usuario_id, ticker, mercado_codigo, cantidad, cantidad_reservada, costo_promedio,
                actualizada_en)
            VALUES (:u, 'AAPL', 'NASDAQ', :c, 0, 200, now())""")
            .param("u", usuario).param("c", new BigDecimal(acciones)).update();
        return usuario;
    }

    /** Lanza {@link #HILOS} reservas a la vez y cuenta cuántas pasaron. */
    private int enParalelo(UUID usuario, Lado lado, String cantidad, String monto) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(HILOS);
        CountDownLatch salida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        BigDecimal unidades = new BigDecimal(cantidad);
        BigDecimal dinero = monto == null ? null : new BigDecimal(monto);
        Callable<Boolean> tarea = () -> {
            salida.await();
            try {
                reservas.reservar(new SolicitudReserva(UUID.randomUUID(), usuario, lado, "AAPL", "NASDAQ",
                    unidades, dinero));
                return true;
            } catch (OperacionRechazadaException e) {
                return false;
            }
        };
        for (int i = 0; i < HILOS; i++) {
            resultados.add(pool.submit(tarea));
        }
        salida.countDown();
        int exitosas = 0;
        for (Future<Boolean> r : resultados) {
            exitosas += r.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();
        return exitosas;
    }

    @Test
    void ventasConcurrentesNoReservanMasAccionesDeLasQueHay() throws Exception {
        UUID usuario = usuarioCon("0", "10");

        // 8 ventas de 3 acciones sobre 10: solo caben 3.
        assertThat(enParalelo(usuario, Lado.VENTA, "3", null)).isEqualTo(3);

        var posicion = libro.posicion(usuario, "AAPL").orElseThrow();
        assertThat(posicion.cantidadReservada()).isEqualByComparingTo("9");
        assertThat(posicion.libre()).isEqualByComparingTo("1");
    }

    @Test
    void comprasConcurrentesNoGastanElMismoSaldoDosVeces() throws Exception {
        UUID usuario = usuarioCon("1000", "0");

        // 8 compras que reservan USD 300 cada una sobre USD 1000: solo caben 3.
        assertThat(enParalelo(usuario, Lado.COMPRA, "1", "300")).isEqualTo(3);

        var cuenta = libro.cuenta(usuario).orElseThrow();
        assertThat(cuenta.disponible()).isEqualByComparingTo("100");
        assertThat(cuenta.reservado()).isEqualByComparingTo("900");
        assertThat(cuenta.total()).isEqualByComparingTo("1000");
        assertThat(cuenta.actualizadaEn()).isBefore(Instant.now().plusSeconds(1));
    }
}
