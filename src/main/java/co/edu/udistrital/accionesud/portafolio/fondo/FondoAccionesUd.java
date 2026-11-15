package co.edu.udistrital.accionesud.portafolio.fondo;

import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Libro del fondo de Acciones UD (V3): una cuenta única y sus movimientos append-only.
 * {@link #acreditar} corre dentro de la transacción de la liquidación, así que la comisión
 * cobrada al usuario y su entrada al fondo se confirman o se deshacen juntas.
 */
@Repository
public class FondoAccionesUd {

    private static final String DESDE = "desde";
    private static final String HASTA = "hasta";

    private final JdbcClient jdbc;

    public FondoAccionesUd(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Suma la parte de Acciones UD de una comisión al fondo y deja el movimiento con su saldo. */
    public MovimientoFondo acreditar(Movimiento origen, ComisionCobrada c, Instant ahora) {
        Cuenta cuenta = jdbc.sql("SELECT saldo, movimientos FROM fondo_cuenta WHERE id = 1 FOR UPDATE")
            .query((rs, n) -> new Cuenta(rs.getBigDecimal("saldo"), rs.getLong("movimientos"))).single();
        BigDecimal saldo = cuenta.saldo().add(c.parteAccionesUd());
        long secuencia = cuenta.movimientos() + 1;
        MovimientoFondo m = new MovimientoFondo(UUID.randomUUID(), secuencia, "COMISION", c.parteAccionesUd(), saldo,
            c.base(), c.porcentaje(), c.total(), c.parteComisionista(), origen.id(), origen.ordenId(),
            origen.usuarioId(), c.comisionistaId(), origen.tipo().name(), origen.ticker(), origen.ocurridoEn());
        jdbc.sql("""
            INSERT INTO fondo_movimiento (id, secuencia, tipo, monto, saldo, base, porcentaje, comision_total,
                parte_comisionista, movimiento_id, orden_id, usuario_id, comisionista_id, tipo_movimiento, ticker,
                ocurrido_en)
            VALUES (:id, :secuencia, :tipo, :monto, :saldo, :base, :pct, :total, :comisionista, :mov, :orden,
                :usuario, :comisionistaId, :tipoMov, :ticker, :ocurrido)""")
            .param("id", m.id()).param("secuencia", m.secuencia()).param("tipo", m.tipo())
            .param("monto", m.monto()).param("saldo", m.saldo()).param("base", m.base())
            .param("pct", m.porcentaje()).param("total", m.comisionTotal())
            .param("comisionista", m.parteComisionista()).param("mov", m.movimientoId())
            .param("orden", m.ordenId()).param("usuario", m.usuarioId()).param("comisionistaId", m.comisionistaId())
            .param("tipoMov", m.tipoMovimiento()).param("ticker", m.ticker())
            .param("ocurrido", Timestamp.from(m.ocurridoEn())).update();
        jdbc.sql("UPDATE fondo_cuenta SET saldo = :saldo, movimientos = :n, actualizado_en = :ahora WHERE id = 1")
            .param("saldo", saldo).param("n", secuencia).param("ahora", Timestamp.from(ahora)).update();
        return m;
    }

    public Cuenta cuenta() {
        return jdbc.sql("SELECT saldo, movimientos FROM fondo_cuenta WHERE id = 1")
            .query((rs, n) -> new Cuenta(rs.getBigDecimal("saldo"), rs.getLong("movimientos"))).single();
    }

    /** Totales del periodo [desde, hasta). */
    public Totales totales(Instant desde, Instant hasta) {
        return jdbc.sql("""
            SELECT COUNT(*) AS n, COALESCE(SUM(monto), 0) AS aud, COALESCE(SUM(comision_total), 0) AS total,
                   COALESCE(SUM(parte_comisionista), 0) AS com, COALESCE(SUM(base), 0) AS base,
                   COUNT(*) FILTER (WHERE comisionista_id IS NOT NULL) AS con_comisionista
            FROM fondo_movimiento WHERE ocurrido_en >= :desde AND ocurrido_en < :hasta""")
            .param(DESDE, Timestamp.from(desde)).param(HASTA, Timestamp.from(hasta))
            .query((rs, n) -> new Totales(rs.getLong("n"), rs.getBigDecimal("aud"), rs.getBigDecimal("total"),
                rs.getBigDecimal("com"), rs.getBigDecimal("base"), rs.getLong("con_comisionista")))
            .single();
    }

    /** Entradas por mes (AAAA-MM, hora UTC) del periodo. */
    public List<PorMes> porMes(Instant desde, Instant hasta) {
        return jdbc.sql("""
            SELECT to_char(date_trunc('month', ocurrido_en AT TIME ZONE 'UTC'), 'YYYY-MM') AS mes,
                   COUNT(*) AS n, SUM(monto) AS aud, SUM(comision_total) AS total
            FROM fondo_movimiento WHERE ocurrido_en >= :desde AND ocurrido_en < :hasta
            GROUP BY 1 ORDER BY 1""")
            .param(DESDE, Timestamp.from(desde)).param(HASTA, Timestamp.from(hasta))
            .query((rs, n) -> new PorMes(rs.getString("mes"), rs.getLong("n"), rs.getBigDecimal("aud"),
                rs.getBigDecimal("total")))
            .list();
    }

    /** Movimientos del periodo, del más reciente al más antiguo. */
    public List<MovimientoFondo> movimientos(Instant desde, Instant hasta, UUID comisionista, int limite,
            int desplazamiento) {
        String sql = "SELECT * FROM fondo_movimiento WHERE ocurrido_en >= :desde AND ocurrido_en < :hasta"
            + (comisionista == null ? "" : " AND comisionista_id = :comisionista")
            + " ORDER BY secuencia DESC LIMIT :limite OFFSET :offset";
        JdbcClient.StatementSpec consulta = jdbc.sql(sql)
            .param(DESDE, Timestamp.from(desde)).param(HASTA, Timestamp.from(hasta))
            .param("limite", limite).param("offset", desplazamiento);
        if (comisionista != null) {
            consulta = consulta.param("comisionista", comisionista);
        }
        return consulta.query((rs, n) -> de(rs)).list();
    }

    public long contar(Instant desde, Instant hasta, UUID comisionista) {
        String sql = "SELECT COUNT(*) FROM fondo_movimiento WHERE ocurrido_en >= :desde AND ocurrido_en < :hasta"
            + (comisionista == null ? "" : " AND comisionista_id = :comisionista");
        JdbcClient.StatementSpec consulta = jdbc.sql(sql)
            .param(DESDE, Timestamp.from(desde)).param(HASTA, Timestamp.from(hasta));
        if (comisionista != null) {
            consulta = consulta.param("comisionista", comisionista);
        }
        return consulta.query(Long.class).single();
    }

    /**
     * Revisa el libro completo: la secuencia no tiene huecos, cada saldo es el anterior más
     * su monto y el último coincide con el de la cuenta. Devuelve las inconsistencias.
     */
    public List<String> verificar() {
        List<String> problemas = new ArrayList<>();
        BigDecimal[] saldo = {BigDecimal.ZERO.setScale(2)};
        long[] esperada = {1};
        jdbc.sql("SELECT secuencia, monto, saldo FROM fondo_movimiento ORDER BY secuencia").query(rs -> {
            long secuencia = rs.getLong("secuencia");
            if (secuencia != esperada[0]) {
                problemas.add("Falta la secuencia " + esperada[0] + " (sigue " + secuencia + ")");
            }
            saldo[0] = saldo[0].add(rs.getBigDecimal("monto"));
            if (saldo[0].compareTo(rs.getBigDecimal("saldo")) != 0) {
                problemas.add("Saldo de la secuencia " + secuencia + " no cuadra: " + rs.getBigDecimal("saldo")
                    + " y debía ser " + saldo[0]);
                saldo[0] = rs.getBigDecimal("saldo");
            }
            esperada[0] = secuencia + 1;
        });
        Cuenta cuenta = cuenta();
        if (cuenta.saldo().compareTo(saldo[0]) != 0) {
            problemas.add("El saldo de la cuenta (" + cuenta.saldo() + ") no es el del último movimiento ("
                + saldo[0] + ")");
        }
        if (cuenta.movimientos() != esperada[0] - 1) {
            problemas.add("La cuenta dice " + cuenta.movimientos() + " movimientos y el libro tiene "
                + (esperada[0] - 1));
        }
        return problemas;
    }

    private static MovimientoFondo de(ResultSet rs) throws SQLException {
        return new MovimientoFondo(rs.getObject("id", UUID.class), rs.getLong("secuencia"), rs.getString("tipo"),
            rs.getBigDecimal("monto"), rs.getBigDecimal("saldo"), rs.getBigDecimal("base"),
            rs.getBigDecimal("porcentaje"), rs.getBigDecimal("comision_total"),
            rs.getBigDecimal("parte_comisionista"), rs.getObject("movimiento_id", UUID.class),
            rs.getObject("orden_id", UUID.class), rs.getObject("usuario_id", UUID.class),
            rs.getObject("comisionista_id", UUID.class), rs.getString("tipo_movimiento"), rs.getString("ticker"),
            rs.getTimestamp("ocurrido_en").toInstant());
    }

    public record Cuenta(BigDecimal saldo, long movimientos) {
    }

    public record Totales(long movimientos, BigDecimal accionesUd, BigDecimal comisiones, BigDecimal comisionistas,
            BigDecimal volumen, long conComisionista) {
    }

    public record PorMes(String mes, long movimientos, BigDecimal accionesUd, BigDecimal comisiones) {
    }

    /** Fila del libro del fondo. */
    public record MovimientoFondo(UUID id, long secuencia, String tipo, BigDecimal monto, BigDecimal saldo,
            BigDecimal base, BigDecimal porcentaje, BigDecimal comisionTotal, BigDecimal parteComisionista,
            UUID movimientoId, UUID ordenId, UUID usuarioId, UUID comisionistaId, String tipoMovimiento,
            String ticker, Instant ocurridoEn) {
    }
}
