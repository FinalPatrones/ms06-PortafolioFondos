package co.edu.udistrital.accionesud.portafolio.libro;

import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.dominio.PygRealizada;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.EstadoReserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.TipoReserva;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Acceso a {@code bd_portafolio} con SQL explícito. Los métodos {@code ...ParaActualizar}
 * bloquean la fila ({@code SELECT ... FOR UPDATE}) y deben llamarse dentro de una
 * transacción: así dos órdenes simultáneas no gastan el mismo saldo. Las lecturas pesadas
 * (portafolio, PyG y lista de movimientos) están en {@link LecturasDb02}.
 */
@Repository
public class LibroContable {

    private static final String USUARIO = "usuario";
    private static final String TICKER = "ticker";
    private static final String AHORA = "ahora";

    private final JdbcClient jdbc;

    public LibroContable(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- cuenta_saldo

    public Optional<CuentaSaldo> cuenta(UUID usuarioId) {
        return jdbc.sql("SELECT * FROM cuenta_saldo WHERE usuario_id = :usuario")
            .param(USUARIO, usuarioId).query((rs, n) -> cuentaDe(rs)).optional();
    }

    /** Crea la cuenta en cero si no existe y la devuelve bloqueada. */
    public CuentaSaldo cuentaParaActualizar(UUID usuarioId, Instant ahora) {
        jdbc.sql("""
            INSERT INTO cuenta_saldo (usuario_id, actualizada_en) VALUES (:usuario, :ahora)
            ON CONFLICT (usuario_id) DO NOTHING""")
            .param(USUARIO, usuarioId).param(AHORA, fecha(ahora)).update();
        return jdbc.sql("SELECT * FROM cuenta_saldo WHERE usuario_id = :usuario FOR UPDATE")
            .param(USUARIO, usuarioId).query((rs, n) -> cuentaDe(rs)).single();
    }

    public void guardar(CuentaSaldo cuenta) {
        jdbc.sql("""
            UPDATE cuenta_saldo SET disponible = :disponible, reservado = :reservado,
                version = version + 1, actualizada_en = :ahora
            WHERE usuario_id = :usuario""")
            .param("disponible", cuenta.disponible()).param("reservado", cuenta.reservado())
            .param(AHORA, fecha(cuenta.actualizadaEn())).param(USUARIO, cuenta.usuarioId()).update();
    }

    // ---------------------------------------------------------------- posicion

    public Optional<Posicion> posicionParaActualizar(UUID usuarioId, String ticker) {
        return jdbc.sql("SELECT * FROM posicion WHERE usuario_id = :usuario AND ticker = :ticker FOR UPDATE")
            .param(USUARIO, usuarioId).param(TICKER, ticker).query((rs, n) -> posicionDe(rs)).optional();
    }

    public Optional<Posicion> posicion(UUID usuarioId, String ticker) {
        return jdbc.sql("SELECT * FROM posicion WHERE usuario_id = :usuario AND ticker = :ticker AND cantidad > 0")
            .param(USUARIO, usuarioId).param(TICKER, ticker).query((rs, n) -> posicionDe(rs)).optional();
    }

    public void guardar(Posicion p) {
        jdbc.sql("""
            INSERT INTO posicion (usuario_id, ticker, mercado_codigo, cantidad, cantidad_reservada,
                costo_promedio, actualizada_en)
            VALUES (:usuario, :ticker, :mercado, :cantidad, :reservada, :costo, :ahora)
            ON CONFLICT (usuario_id, ticker) DO UPDATE SET cantidad = EXCLUDED.cantidad,
                cantidad_reservada = EXCLUDED.cantidad_reservada, costo_promedio = EXCLUDED.costo_promedio,
                actualizada_en = EXCLUDED.actualizada_en""")
            .param(USUARIO, p.usuarioId()).param(TICKER, p.ticker()).param("mercado", p.mercadoCodigo())
            .param("cantidad", p.cantidad()).param("reservada", p.cantidadReservada())
            .param("costo", p.costoPromedio()).param(AHORA, fecha(p.actualizadaEn())).update();
    }

    // ---------------------------------------------------------------- reserva

    public Optional<Reserva> reservaDeOrden(UUID ordenId) {
        return jdbc.sql("SELECT * FROM reserva WHERE orden_id = :orden")
            .param("orden", ordenId).query((rs, n) -> reservaDe(rs)).optional();
    }

    public Optional<Reserva> reservaParaActualizar(UUID reservaId) {
        return jdbc.sql("SELECT * FROM reserva WHERE id = :id FOR UPDATE")
            .param("id", reservaId).query((rs, n) -> reservaDe(rs)).optional();
    }

    public void insertar(Reserva r) {
        jdbc.sql("""
            INSERT INTO reserva (id, orden_id, usuario_id, tipo, monto, ticker, cantidad, pendiente, estado,
                creada_en)
            VALUES (:id, :orden, :usuario, :tipo, :monto, :ticker, :cantidad, :pendiente, :estado, :ahora)""")
            .param("id", r.id()).param("orden", r.ordenId()).param(USUARIO, r.usuarioId())
            .param("tipo", r.tipo().name()).param("monto", r.monto()).param(TICKER, r.ticker())
            .param("cantidad", r.cantidad()).param("pendiente", r.pendiente()).param("estado", r.estado().name())
            .param(AHORA, fecha(r.creadaEn())).update();
    }

    public void actualizar(Reserva r) {
        jdbc.sql("UPDATE reserva SET pendiente = :pendiente, estado = :estado, cerrada_en = :cerrada WHERE id = :id")
            .param("pendiente", r.pendiente()).param("estado", r.estado().name())
            .param("cerrada", r.cerradaEn() == null ? null : fecha(r.cerradaEn())).param("id", r.id()).update();
    }

    // ---------------------------------------------------------------- movimiento

    public boolean existeReferencia(String referencia) {
        return jdbc.sql("SELECT COUNT(*) FROM movimiento WHERE referencia = :ref")
            .param("ref", referencia).query(Long.class).single() > 0;
    }

    public Optional<Movimiento> movimientoPorReferencia(String referencia) {
        return jdbc.sql("SELECT * FROM movimiento WHERE referencia = :ref")
            .param("ref", referencia).query((rs, n) -> movimientoDe(rs)).optional();
    }

    public void insertar(Movimiento m) {
        jdbc.sql("""
            INSERT INTO movimiento (id, usuario_id, tipo, orden_id, reserva_id, monto, ticker, cantidad, precio,
                referencia, ocurrido_en)
            VALUES (:id, :usuario, :tipo, :orden, :reserva, :monto, :ticker, :cantidad, :precio, :ref, :ahora)""")
            .param("id", m.id()).param(USUARIO, m.usuarioId()).param("tipo", m.tipo().name())
            .param("orden", m.ordenId()).param("reserva", m.reservaId()).param("monto", m.monto())
            .param(TICKER, m.ticker()).param("cantidad", m.cantidad()).param("precio", m.precio())
            .param("ref", m.referencia()).param(AHORA, fecha(m.ocurridoEn())).update();
    }

    /**
     * Movimientos de un tipo en [desde, hasta) y su monto absoluto total, para los límites del
     * custodio. Se lee del primario (db01): lo recién escrito tiene que contar.
     */
    public FondosDelDia fondosEnVentana(UUID usuarioId, TipoMovimiento tipo, Instant desde, Instant hasta) {
        return jdbc.sql("""
            SELECT COUNT(*) AS n, COALESCE(SUM(ABS(monto)), 0) AS total FROM movimiento
            WHERE usuario_id = :usuario AND tipo = :tipo AND ocurrido_en >= :desde AND ocurrido_en < :hasta""")
            .param(USUARIO, usuarioId).param("tipo", tipo.name()).param("desde", fecha(desde))
            .param("hasta", fecha(hasta))
            .query((rs, n) -> new FondosDelDia(rs.getInt("n"), rs.getBigDecimal("total"))).single();
    }

    /**
     * Movimientos de un tipo desde {@code desde}, del más nuevo al más viejo (como mucho
     * {@code limite}). Del primario: un depósito recién acreditado tiene que contar.
     */
    public List<Movimiento> movimientosDesde(UUID usuarioId, TipoMovimiento tipo, Instant desde, int limite) {
        return jdbc.sql("""
            SELECT * FROM movimiento WHERE usuario_id = :usuario AND tipo = :tipo AND ocurrido_en >= :desde
            ORDER BY ocurrido_en DESC LIMIT :limite""")
            .param(USUARIO, usuarioId).param("tipo", tipo.name()).param("desde", fecha(desde))
            .param("limite", limite).query((rs, n) -> movimientoDe(rs)).list();
    }

    /** Cuántos movimientos y por cuánto (valor absoluto). */
    public record FondosDelDia(int cantidad, BigDecimal total) {
    }

    public Optional<Movimiento> movimiento(UUID usuarioId, UUID id) {
        return jdbc.sql("SELECT * FROM movimiento WHERE id = :id AND usuario_id = :usuario")
            .param("id", id).param(USUARIO, usuarioId).query((rs, n) -> movimientoDe(rs)).optional();
    }

    // ---------------------------------------------------------------- comision y pyg

    public void insertarComision(UUID movimientoId, ComisionCobrada c) {
        jdbc.sql("""
            INSERT INTO comision (movimiento_id, base, porcentaje, total, parte_acciones_ud, parte_comisionista,
                comisionista_id)
            VALUES (:mov, :base, :pct, :total, :aud, :com, :comisionista)""")
            .param("mov", movimientoId).param("base", c.base()).param("pct", c.porcentaje())
            .param("total", c.total()).param("aud", c.parteAccionesUd()).param("com", c.parteComisionista())
            .param("comisionista", c.comisionistaId()).update();
    }

    public Optional<ComisionCobrada> comisionDe(UUID movimientoId) {
        return jdbc.sql("SELECT * FROM comision WHERE movimiento_id = :mov").param("mov", movimientoId)
            .query((rs, n) -> new ComisionCobrada(rs.getBigDecimal("base"), rs.getBigDecimal("porcentaje"),
                rs.getBigDecimal("total"), rs.getBigDecimal("parte_acciones_ud"),
                rs.getBigDecimal("parte_comisionista"), rs.getObject("comisionista_id", UUID.class)))
            .optional();
    }

    /**
     * Comisión cobrada por cada orden (suma de sus ejecuciones parciales), para mostrarle al
     * comisionista y al cliente el reparto real de las órdenes firmadas (escenario 6).
     */
    public List<ComisionOrden> comisionesDeOrdenes(Collection<UUID> ordenes) {
        if (ordenes.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
            SELECT m.orden_id, SUM(c.base) AS base, MAX(c.porcentaje) AS porcentaje, SUM(c.total) AS total,
                   SUM(c.parte_acciones_ud) AS parte_acciones_ud, SUM(c.parte_comisionista) AS parte_comisionista
            FROM comision c JOIN movimiento m ON m.id = c.movimiento_id
            WHERE m.orden_id IN (:ordenes)
            GROUP BY m.orden_id""")
            .param("ordenes", ordenes)
            .query((rs, n) -> new ComisionOrden(rs.getObject("orden_id", UUID.class), rs.getBigDecimal("base"),
                rs.getBigDecimal("porcentaje"), rs.getBigDecimal("total"), rs.getBigDecimal("parte_acciones_ud"),
                rs.getBigDecimal("parte_comisionista")))
            .list();
    }

    /** Comisión total de una orden: valor operado, porcentaje y reparto. */
    public record ComisionOrden(UUID ordenId, BigDecimal base, BigDecimal porcentaje, BigDecimal total,
            BigDecimal parteAccionesUd, BigDecimal parteComisionista) {
    }

    public void insertarPyg(UUID movimientoId, PygRealizada p) {
        jdbc.sql("INSERT INTO pyg_realizada (movimiento_id, costo_base, ingreso, resultado) "
                + "VALUES (:mov, :costo, :ingreso, :resultado)")
            .param("mov", movimientoId).param("costo", p.costoBase()).param("ingreso", p.ingreso())
            .param("resultado", p.resultado()).update();
    }

    public Optional<PygRealizada> pygDe(UUID movimientoId) {
        return jdbc.sql("SELECT * FROM pyg_realizada WHERE movimiento_id = :mov").param("mov", movimientoId)
            .query((rs, n) -> new PygRealizada(rs.getBigDecimal("costo_base"), rs.getBigDecimal("ingreso"),
                rs.getBigDecimal("resultado")))
            .optional();
    }

    // ---------------------------------------------------------------- parametros

    /** Porcentaje vigente del mercado o, si no tiene, el de {@code '*'}. */
    public BigDecimal porcentajeComision(String mercadoCodigo, Instant ahora) {
        return jdbc.sql("""
            SELECT porcentaje FROM parametro_comision
            WHERE mercado_codigo IN (:mercado, '*') AND vigente_desde <= :ahora
            ORDER BY CASE WHEN mercado_codigo = '*' THEN 1 ELSE 0 END, vigente_desde DESC
            LIMIT 1""")
            .param("mercado", mercadoCodigo == null ? "*" : mercadoCodigo).param(AHORA, fecha(ahora))
            .query(BigDecimal.class).single();
    }

    /** {@code [pctAccionesUd, pctComisionista]} vigentes. */
    public BigDecimal[] division(Instant ahora) {
        return jdbc.sql("""
            SELECT pct_acciones_ud, pct_comisionista FROM parametro_division
            WHERE vigente_desde <= :ahora ORDER BY vigente_desde DESC LIMIT 1""")
            .param(AHORA, fecha(ahora))
            .query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)}).single();
    }

    /** Porcentaje vigente de cada mercado con parámetro propio (incluye {@code '*'}). */
    public List<ParametroComision> parametrosComision(Instant ahora) {
        return jdbc.sql("""
            SELECT DISTINCT ON (mercado_codigo) mercado_codigo, porcentaje, vigente_desde FROM parametro_comision
            WHERE vigente_desde <= :ahora ORDER BY mercado_codigo, vigente_desde DESC""")
            .param(AHORA, fecha(ahora))
            .query((rs, n) -> new ParametroComision(rs.getString(1), rs.getBigDecimal(2), instante(rs, 3)))
            .list();
    }

    public void nuevoPorcentaje(String mercadoCodigo, BigDecimal porcentaje, Instant desde) {
        jdbc.sql("INSERT INTO parametro_comision (mercado_codigo, vigente_desde, porcentaje) "
                + "VALUES (:mercado, :desde, :pct)")
            .param("mercado", mercadoCodigo).param("desde", fecha(desde)).param("pct", porcentaje).update();
    }

    public void nuevaDivision(BigDecimal pctAccionesUd, BigDecimal pctComisionista, Instant desde) {
        jdbc.sql("INSERT INTO parametro_division (vigente_desde, pct_acciones_ud, pct_comisionista) "
                + "VALUES (:desde, :aud, :com)")
            .param("desde", fecha(desde)).param("aud", pctAccionesUd).param("com", pctComisionista).update();
    }

    /** Parámetro de comisión vigente de un mercado. */
    public record ParametroComision(String mercadoCodigo, BigDecimal porcentaje, Instant vigenteDesde) {
    }

    // ---------------------------------------------------------------- inbox y outbox

    /** Anota el evento; {@code false} si ya estaba (entrega repetida). */
    public boolean registrarInbox(UUID eventId, String tipo, Instant ahora) {
        return jdbc.sql("""
            INSERT INTO inbox (event_id, tipo_evento, recibido_en, procesado_en) VALUES (:id, :tipo, :ahora, :ahora)
            ON CONFLICT (event_id) DO NOTHING""")
            .param("id", eventId).param("tipo", tipo).param(AHORA, fecha(ahora)).update() == 1;
    }

    public void insertarOutbox(EventoOutbox e) {
        jdbc.sql("""
            INSERT INTO outbox (id, agregado_tipo, agregado_id, tipo_evento, payload, creado_en)
            VALUES (:id, :agregadoTipo, :agregadoId, :tipo, CAST(:payload AS JSONB), :ahora)""")
            .param("id", e.id()).param("agregadoTipo", e.agregadoTipo()).param("agregadoId", e.agregadoId())
            .param("tipo", e.tipo()).param("payload", e.payload()).param(AHORA, fecha(e.creadoEn())).update();
    }

    /** Pendientes de publicar, bloqueados para que otra réplica no los tome. */
    public List<EventoOutbox> tomarPendientes(int lote) {
        return jdbc.sql("""
            SELECT id, agregado_tipo, agregado_id, tipo_evento, payload::text AS payload, creado_en FROM outbox
            WHERE publicado_en IS NULL ORDER BY creado_en LIMIT :lote FOR UPDATE SKIP LOCKED""")
            .param("lote", lote)
            .query((rs, n) -> new EventoOutbox(rs.getObject("id", UUID.class), rs.getString("agregado_tipo"),
                rs.getObject("agregado_id", UUID.class), rs.getString("tipo_evento"), rs.getString("payload"),
                instante(rs, "creado_en")))
            .list();
    }

    public void marcarPublicados(Collection<UUID> ids, Instant ahora) {
        jdbc.sql("UPDATE outbox SET publicado_en = :ahora WHERE id IN (:ids)")
            .param(AHORA, fecha(ahora)).param("ids", ids).update();
    }

    /** Fila de {@code outbox}: el payload ya es el JSON plano del evento. */
    public record EventoOutbox(UUID id, String agregadoTipo, UUID agregadoId, String tipo, String payload,
            Instant creadoEn) {
    }

    // ---------------------------------------------------------------- mapeos

    static OffsetDateTime fecha(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        OffsetDateTime valor = rs.getObject(columna, OffsetDateTime.class);
        return valor == null ? null : valor.toInstant();
    }

    private static Instant instante(ResultSet rs, int columna) throws SQLException {
        OffsetDateTime valor = rs.getObject(columna, OffsetDateTime.class);
        return valor == null ? null : valor.toInstant();
    }

    private static CuentaSaldo cuentaDe(ResultSet rs) throws SQLException {
        return new CuentaSaldo(rs.getObject("usuario_id", UUID.class), rs.getString("moneda"),
            rs.getBigDecimal("disponible"), rs.getBigDecimal("reservado"), instante(rs, "actualizada_en"));
    }

    static Posicion posicionDe(ResultSet rs) throws SQLException {
        return new Posicion(rs.getObject("usuario_id", UUID.class), rs.getString(TICKER),
            rs.getString("mercado_codigo"), rs.getBigDecimal("cantidad"), rs.getBigDecimal("cantidad_reservada"),
            rs.getBigDecimal("costo_promedio"), instante(rs, "actualizada_en"));
    }

    private static Reserva reservaDe(ResultSet rs) throws SQLException {
        return new Reserva(rs.getObject("id", UUID.class), rs.getObject("orden_id", UUID.class),
            rs.getObject("usuario_id", UUID.class), TipoReserva.valueOf(rs.getString("tipo")),
            rs.getBigDecimal("monto"), rs.getString(TICKER), rs.getBigDecimal("cantidad"),
            rs.getBigDecimal("pendiente"), EstadoReserva.valueOf(rs.getString("estado")),
            instante(rs, "creada_en"), instante(rs, "cerrada_en"));
    }

    static Movimiento movimientoDe(ResultSet rs) throws SQLException {
        return new Movimiento(rs.getObject("id", UUID.class), rs.getObject("usuario_id", UUID.class),
            TipoMovimiento.valueOf(rs.getString("tipo")), rs.getObject("orden_id", UUID.class),
            rs.getObject("reserva_id", UUID.class), rs.getBigDecimal("monto"), rs.getString(TICKER),
            rs.getBigDecimal("cantidad"), rs.getBigDecimal("precio"), rs.getString("referencia"),
            instante(rs, "ocurrido_en"));
    }
}
