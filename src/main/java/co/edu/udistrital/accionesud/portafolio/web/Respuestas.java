package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.PygRealizada;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva;
import co.edu.udistrital.accionesud.portafolio.servicio.FondosServicio.Detalle;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Cuerpos de respuesta de la API. Los montos van como números JSON con su escala. */
public interface Respuestas {

    /** {@code GET /fondos/saldo}. */
    record SaldoDto(BigDecimal disponible, BigDecimal reservado, BigDecimal total, String moneda,
            Instant actualizadoEn) {

        public static SaldoDto de(CuentaSaldo c) {
            return new SaldoDto(c.disponible(), c.reservado(), c.total(), c.moneda(), c.actualizadaEn());
        }
    }

    /** Fila del libro. */
    record MovimientoDto(UUID id, String tipo, BigDecimal monto, UUID ordenId, String ticker,
            BigDecimal cantidad, BigDecimal precio, Instant ocurridoEn) {

        public static MovimientoDto de(Movimiento m) {
            return new MovimientoDto(m.id(), m.tipo().name(), m.monto(), m.ordenId(), m.ticker(),
                m.cantidad() == null ? null : m.cantidad().stripTrailingZeros(), m.precio(), m.ocurridoEn());
        }
    }

    /** {@code GET /fondos/movimientos/{id}}: el movimiento, su comisión y la PyG de una venta. */
    record DetalleMovimientoDto(MovimientoDto movimiento, BigDecimal valor, ComisionCobrada comision,
            PygRealizada pygRealizada, String transferencia) {

        public static DetalleMovimientoDto de(Detalle d) {
            BigDecimal valor = d.comision().map(ComisionCobrada::base).orElse(d.movimiento().monto().abs());
            return new DetalleMovimientoDto(MovimientoDto.de(d.movimiento()), valor, d.comision().orElse(null),
                d.pyg().orElse(null), d.transferencia());
        }
    }

    /** Reserva creada o liberada para ms04. */
    record ReservaDto(UUID reservaId, UUID ordenId, String tipo, BigDecimal monto, String ticker,
            BigDecimal cantidad, BigDecimal pendiente, String estado) {

        public static ReservaDto de(Reserva r) {
            return new ReservaDto(r.id(), r.ordenId(), r.tipo().name(), r.monto(), r.ticker(),
                r.cantidad() == null ? null : r.cantidad().stripTrailingZeros(), r.pendiente().stripTrailingZeros(),
                r.estado().name());
        }
    }
}
