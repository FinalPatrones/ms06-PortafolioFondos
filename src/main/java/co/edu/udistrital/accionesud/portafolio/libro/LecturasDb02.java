package co.edu.udistrital.accionesud.portafolio.libro;

import static co.edu.udistrital.accionesud.portafolio.libro.LibroContable.fecha;

import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Lecturas pesadas de {@code bd_portafolio} desde db02 (S4-10 · AUD-152): posiciones del
 * portafolio, posición de un ticker, ganancia o pérdida realizada y la lista de movimientos.
 *
 * <p>Lo que decide dinero o acaba de escribirse se lee siempre del primario con
 * {@link LibroContable}: el saldo (también el que muestra el portafolio), las reservas, la
 * validación de una venta y el detalle de un movimiento. db02 puede ir unos milisegundos
 * atrasada; hoy es lógica y apunta a la misma base de db01 (inf05).
 *
 * <p>Usa su propio pool de solo lectura, que no se publica como {@link DataSource} para no
 * desplazar el primario que configura Spring Boot. Sin {@code DB02_JDBC_DATABASE_URL} lee del
 * primario y ms06 arranca igual.
 */
@Repository
public class LecturasDb02 implements DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(LecturasDb02.class);
    private static final String USUARIO = "usuario";

    private final HikariDataSource propio;
    private final JdbcClient jdbc;

    public LecturasDb02(PropiedadesDb02 propiedades, DataSource primario) {
        if (propiedades.configurada()) {
            this.propio = pool(propiedades);
            this.jdbc = JdbcClient.create(propio);
        } else {
            LOG.warn("DB02_JDBC_DATABASE_URL vacío: portafolio, PyG y movimientos se leen del primario db01");
            this.propio = null;
            this.jdbc = JdbcClient.create(primario);
        }
    }

    /**
     * Pool de db02 de solo lectura. Arranca perezoso (sin conectarse al construirlo): si db02
     * no responde fallan las consultas, no el arranque de ms06.
     */
    static HikariDataSource pool(PropiedadesDb02 propiedades) {
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName("ms06-db02");
        ds.setJdbcUrl(propiedades.url());
        ds.setUsername(propiedades.usuario());
        ds.setPassword(propiedades.clave());
        ds.setMaximumPoolSize(Math.max(1, propiedades.pool()));
        ds.setReadOnly(true);
        // Con autocommit, pgJDBC ignora setReadOnly salvo con readOnlyMode=always: sin esto el pool escribe.
        ds.addDataSourceProperty("readOnlyMode", "always");
        return ds;
    }

    /** Verdadero si las lecturas van al pool de db02; falso si van al primario. */
    public boolean usaDb02() {
        return propio != null;
    }

    @Override
    public void destroy() {
        if (propio != null) {
            propio.close();
        }
    }

    /** Posiciones abiertas (cantidad mayor que cero), por ticker. */
    public List<Posicion> posiciones(UUID usuarioId) {
        return jdbc.sql("SELECT * FROM posicion WHERE usuario_id = :usuario AND cantidad > 0 ORDER BY ticker")
            .param(USUARIO, usuarioId).query((rs, n) -> LibroContable.posicionDe(rs)).list();
    }

    /** Posición abierta de un ticker, para consultarla (la venta se valida contra el primario). */
    public Optional<Posicion> posicion(UUID usuarioId, String ticker) {
        return jdbc.sql("SELECT * FROM posicion WHERE usuario_id = :usuario AND ticker = :ticker AND cantidad > 0")
            .param(USUARIO, usuarioId).param("ticker", ticker).query((rs, n) -> LibroContable.posicionDe(rs))
            .optional();
    }

    /**
     * Movimientos del usuario, del más reciente al más viejo. Los filtros nulos no se aplican;
     * {@code ticker} sirve para el desglose de compras de una posición en el portafolio.
     */
    public List<Movimiento> movimientos(UUID usuarioId, TipoMovimiento tipo, String ticker, Instant desde,
            Instant hasta, int limite, int salto) {
        return jdbc.sql("""
            SELECT * FROM movimiento
            WHERE usuario_id = :usuario
              AND (CAST(:tipo AS VARCHAR) IS NULL OR tipo = :tipo)
              AND (CAST(:ticker AS VARCHAR) IS NULL OR ticker = :ticker)
              AND (CAST(:desde AS TIMESTAMPTZ) IS NULL OR ocurrido_en >= :desde)
              AND (CAST(:hasta AS TIMESTAMPTZ) IS NULL OR ocurrido_en < :hasta)
            ORDER BY ocurrido_en DESC, id
            LIMIT :limite OFFSET :salto""")
            .param(USUARIO, usuarioId).param("tipo", tipo == null ? null : tipo.name())
            .param("ticker", ticker)
            .param("desde", desde == null ? null : fecha(desde)).param("hasta", hasta == null ? null : fecha(hasta))
            .param("limite", limite).param("salto", salto).query((rs, n) -> LibroContable.movimientoDe(rs)).list();
    }

    /** Suma de la ganancia o pérdida realizada del usuario en [desde, hasta). */
    public BigDecimal pygRealizada(UUID usuarioId, Instant desde, Instant hasta) {
        return jdbc.sql("""
            SELECT COALESCE(SUM(p.resultado), 0) FROM pyg_realizada p
            JOIN movimiento m ON m.id = p.movimiento_id
            WHERE m.usuario_id = :usuario AND m.ocurrido_en >= :desde AND m.ocurrido_en < :hasta""")
            .param(USUARIO, usuarioId).param("desde", fecha(desde)).param("hasta", fecha(hasta))
            .query(BigDecimal.class).single();
    }
}
