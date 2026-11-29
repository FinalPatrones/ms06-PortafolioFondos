package co.edu.udistrital.accionesud.portafolio.liquidaciones;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Comisiones de los comisionistas y sus liquidaciones (V4, HU-66). Una comisión está
 * pendiente mientras {@code comision.liquidacion_id} es nulo; al liquidar se le asigna una
 * sola vez (lo protege un trigger) y la liquidación queda append-only.
 */
@Repository
public class LiquidacionesComisionistas {

    private static final String COLUMNAS_COMISION = """
        SELECT c.movimiento_id, c.comisionista_id, c.base, c.porcentaje, c.total, c.parte_comisionista,
               c.liquidacion_id, m.orden_id, m.usuario_id, m.ticker, m.tipo, m.ocurrido_en
        FROM comision c JOIN movimiento m ON m.id = c.movimiento_id
        """;
    private static final String SQL_PENDIENTES = COLUMNAS_COMISION
        + " WHERE c.comisionista_id IS NOT NULL AND c.liquidacion_id IS NULL AND c.parte_comisionista > 0"
        + " AND m.ocurrido_en < :hasta";
    private static final String ORDEN = " ORDER BY m.ocurrido_en, c.movimiento_id";
    private static final String DEL_COMISIONISTA = " AND c.comisionista_id = :comisionista";
    private static final String HASTA = "hasta";
    private static final String COMISIONISTA = "comisionista";

    private final JdbcClient jdbc;

    public LiquidacionesComisionistas(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Comisiones pendientes de todos los comisionistas que ocurrieron antes de {@code hasta}. */
    public List<ComisionComisionista> pendientes(Instant hasta) {
        return jdbc.sql(SQL_PENDIENTES + ORDEN).param(HASTA, Timestamp.from(hasta))
            .query((rs, n) -> comision(rs)).list();
    }

    /** Las pendientes de un comisionista, sin bloquear (consulta del propio comisionista). */
    public List<ComisionComisionista> pendientesDe(UUID comisionista, Instant hasta) {
        return jdbc.sql(SQL_PENDIENTES + DEL_COMISIONISTA + ORDEN)
            .param(HASTA, Timestamp.from(hasta)).param(COMISIONISTA, comisionista)
            .query((rs, n) -> comision(rs)).list();
    }

    /** Las pendientes de un comisionista, bloqueadas para liquidarlas en esta transacción. */
    public List<ComisionComisionista> pendientesParaLiquidar(UUID comisionista, Instant hasta) {
        return jdbc.sql(SQL_PENDIENTES + DEL_COMISIONISTA + ORDEN + " FOR UPDATE OF c")
            .param(HASTA, Timestamp.from(hasta)).param(COMISIONISTA, comisionista)
            .query((rs, n) -> comision(rs)).list();
    }

    public void guardar(Liquidacion l) {
        jdbc.sql("""
            INSERT INTO liquidacion_comisionista (id, comisionista_id, periodo_desde, periodo_hasta, total,
                liquidada_en, fecha_pago, referencia, comisiones, registrada_por, notas)
            VALUES (:id, :comisionista, :desde, :hasta, :total, :liquidada, :pago, :referencia, :comisiones,
                :por, :notas)""")
            .param("id", l.id()).param(COMISIONISTA, l.comisionistaId())
            .param("desde", Date.valueOf(l.periodoDesde())).param(HASTA, Date.valueOf(l.periodoHasta()))
            .param("total", l.total()).param("liquidada", Timestamp.from(l.liquidadaEn()))
            .param("pago", Date.valueOf(l.fechaPago())).param("referencia", l.referencia())
            .param("comisiones", l.comisiones()).param("por", l.registradaPor()).param("notas", l.notas())
            .update();
    }

    /** Marca las comisiones como pagadas en la liquidación; devuelve cuántas cambió. */
    public int asignar(UUID liquidacion, List<UUID> movimientos) {
        return jdbc.sql("UPDATE comision SET liquidacion_id = :liquidacion "
                + "WHERE movimiento_id IN (:movimientos) AND liquidacion_id IS NULL")
            .param("liquidacion", liquidacion).param("movimientos", movimientos).update();
    }

    /** Liquidaciones registradas, de la más reciente a la más antigua. */
    public List<Liquidacion> historial(UUID comisionista, int limite, int desplazamiento) {
        JdbcClient.StatementSpec consulta = jdbc.sql("SELECT * FROM liquidacion_comisionista"
                + (comisionista == null ? "" : " WHERE comisionista_id = :comisionista")
                + " ORDER BY liquidada_en DESC, id LIMIT :limite OFFSET :offset")
            .param("limite", limite).param("offset", desplazamiento);
        if (comisionista != null) {
            consulta = consulta.param(COMISIONISTA, comisionista);
        }
        return consulta.query((rs, n) -> liquidacion(rs)).list();
    }

    public long contar(UUID comisionista) {
        JdbcClient.StatementSpec consulta = jdbc.sql("SELECT COUNT(*) FROM liquidacion_comisionista"
            + (comisionista == null ? "" : " WHERE comisionista_id = :comisionista"));
        if (comisionista != null) {
            consulta = consulta.param(COMISIONISTA, comisionista);
        }
        return consulta.query(Long.class).single();
    }

    public List<Liquidacion> buscar(UUID id) {
        return jdbc.sql("SELECT * FROM liquidacion_comisionista WHERE id = :id").param("id", id)
            .query((rs, n) -> liquidacion(rs)).list();
    }

    /** Comisiones pagadas en una liquidación. */
    public List<ComisionComisionista> comisionesDe(UUID liquidacion) {
        return jdbc.sql(COLUMNAS_COMISION + " WHERE c.liquidacion_id = :liquidacion" + ORDEN)
            .param("liquidacion", liquidacion).query((rs, n) -> comision(rs)).list();
    }

    private static ComisionComisionista comision(ResultSet rs) throws SQLException {
        return new ComisionComisionista(rs.getObject("movimiento_id", UUID.class),
            rs.getObject("comisionista_id", UUID.class), rs.getObject("usuario_id", UUID.class),
            rs.getObject("orden_id", UUID.class), rs.getString("ticker"), rs.getString("tipo"),
            rs.getTimestamp("ocurrido_en").toInstant(), rs.getBigDecimal("base"), rs.getBigDecimal("porcentaje"),
            rs.getBigDecimal("total"), rs.getBigDecimal("parte_comisionista"),
            rs.getObject("liquidacion_id", UUID.class));
    }

    private static Liquidacion liquidacion(ResultSet rs) throws SQLException {
        return new Liquidacion(rs.getObject("id", UUID.class), rs.getObject("comisionista_id", UUID.class),
            rs.getDate("periodo_desde").toLocalDate(), rs.getDate("periodo_hasta").toLocalDate(),
            rs.getBigDecimal("total"), rs.getInt("comisiones"), rs.getDate("fecha_pago").toLocalDate(),
            rs.getString("referencia"), rs.getString("notas"), rs.getObject("registrada_por", UUID.class),
            rs.getTimestamp("liquidada_en").toInstant());
    }

    /** Una comisión cobrada en una ejecución firmada por un comisionista. */
    public record ComisionComisionista(UUID movimientoId, UUID comisionistaId, UUID clienteId, UUID ordenId,
            String ticker, String tipoMovimiento, Instant ocurridoEn, BigDecimal base, BigDecimal porcentaje,
            BigDecimal total, BigDecimal parteComisionista, UUID liquidacionId) {
    }

    /** Pago registrado a un comisionista. */
    public record Liquidacion(UUID id, UUID comisionistaId, LocalDate periodoDesde, LocalDate periodoHasta,
            BigDecimal total, int comisiones, LocalDate fechaPago, String referencia, String notas,
            UUID registradaPor, Instant liquidadaEn) {
    }
}
