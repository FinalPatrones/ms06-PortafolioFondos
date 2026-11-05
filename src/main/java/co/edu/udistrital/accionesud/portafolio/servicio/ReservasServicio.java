package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Lado;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.EstadoReserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.TipoReserva;
import co.edu.udistrital.accionesud.portafolio.eventos.Eventos;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Paso síncrono de la saga de ms04 (S4-06, S4-09): validar y reservar fondos (compra) o
 * acciones (venta), y liberar la reserva (compensación). La cuenta o la posición se
 * bloquean con {@code FOR UPDATE}: dos órdenes simultáneas no reservan el mismo saldo.
 * Reservar es idempotente por {@code ordenId}: un reintento de ms04 devuelve la misma reserva.
 */
@Service
public class ReservasServicio {

    private static final Logger LOG = LoggerFactory.getLogger(ReservasServicio.class);

    private final LibroContable libro;
    private final Eventos eventos;
    private final Clock reloj;

    public ReservasServicio(LibroContable libro, Eventos eventos, Clock reloj) {
        this.libro = libro;
        this.eventos = eventos;
        this.reloj = reloj;
    }

    /** Lo que hace falta para operar frente a lo que hay, sin reservar nada. */
    @Transactional(readOnly = true)
    public Validacion validar(UUID usuarioId, Lado lado, String ticker, BigDecimal cantidad, BigDecimal monto) {
        if (lado == Lado.COMPRA) {
            BigDecimal disponible = libro.cuenta(usuarioId).map(CuentaSaldo::disponible).orElse(BigDecimal.ZERO);
            BigDecimal requerido = Montos.dinero(monto);
            return new Validacion(disponible.compareTo(requerido) >= 0, Montos.dinero(disponible), requerido);
        }
        BigDecimal libre = libro.posicion(usuarioId, ticker).map(Posicion::libre).orElse(BigDecimal.ZERO);
        return new Validacion(libre.compareTo(cantidad) >= 0, libre, cantidad);
    }

    @Transactional
    public Reserva reservar(SolicitudReserva s) {
        Optional<Reserva> existente = libro.reservaDeOrden(s.ordenId());
        if (existente.isPresent()) {
            return existente.get();
        }
        Instant ahora = reloj.instant();
        CuentaSaldo cuenta = libro.cuentaParaActualizar(s.usuarioId(), ahora);
        Reserva reserva;
        if (s.lado() == Lado.COMPRA) {
            BigDecimal monto = Montos.dinero(s.monto());
            if (cuenta.disponible().compareTo(monto) < 0) {
                throw new OperacionRechazadaException(OperacionRechazadaException.FONDOS_INSUFICIENTES,
                    "Saldo insuficiente: disponible USD " + cuenta.disponible() + ", requerido USD " + monto);
            }
            CuentaSaldo despues = cuenta.mover(monto.negate(), monto, ahora);
            libro.guardar(despues);
            reserva = new Reserva(UUID.randomUUID(), s.ordenId(), s.usuarioId(), TipoReserva.FONDOS, monto, null,
                null, monto, EstadoReserva.ACTIVA, ahora, null);
            libro.insertar(reserva);
            saldoActualizado(despues, "RESERVA", monto.negate(), s.ordenId(), ahora);
        } else {
            Posicion posicion = libro.posicionParaActualizar(s.usuarioId(), s.ticker())
                .orElseGet(() -> Posicion.nueva(s.usuarioId(), s.ticker(), s.mercadoCodigo(), ahora));
            if (posicion.libre().compareTo(s.cantidad()) < 0) {
                throw new OperacionRechazadaException(OperacionRechazadaException.ACCIONES_INSUFICIENTES,
                    "Acciones insuficientes de " + s.ticker() + ": disponibles "
                        + posicion.libre().stripTrailingZeros().toPlainString() + ", requeridas "
                        + s.cantidad().stripTrailingZeros().toPlainString());
            }
            libro.guardar(posicion.reservar(s.cantidad(), ahora));
            reserva = new Reserva(UUID.randomUUID(), s.ordenId(), s.usuarioId(), TipoReserva.ACCIONES, null,
                s.ticker(), Montos.cantidad(s.cantidad()), Montos.cantidad(s.cantidad()), EstadoReserva.ACTIVA,
                ahora, null);
            libro.insertar(reserva);
        }
        LOG.info("Reserva {} {} para la orden {}", reserva.id(), reserva.tipo(), s.ordenId());
        return reserva;
    }

    /** Compensación por la API (ms04). Sin efecto si la reserva ya se cerró. */
    @Transactional
    public Reserva liberar(UUID reservaId) {
        Reserva reserva = libro.reservaParaActualizar(reservaId).orElseThrow(() ->
            new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO, "La reserva no existe"));
        return cerrar(reserva, reloj.instant());
    }

    /**
     * Devuelve lo que queda pendiente de la reserva (saldo o acciones) y la cierra.
     * Debe llamarse con la reserva ya bloqueada.
     */
    Reserva cerrar(Reserva reserva, Instant ahora) {
        if (!reserva.activa()) {
            return reserva;
        }
        BigDecimal pendiente = reserva.pendiente();
        if (reserva.tipo() == TipoReserva.FONDOS) {
            CuentaSaldo cuenta = libro.cuentaParaActualizar(reserva.usuarioId(), ahora);
            BigDecimal devuelto = Montos.dinero(pendiente.min(cuenta.reservado()));
            if (devuelto.signum() > 0) {
                CuentaSaldo despues = cuenta.mover(devuelto, devuelto.negate(), ahora);
                libro.guardar(despues);
                saldoActualizado(despues, "LIBERACION", devuelto, reserva.ordenId(), ahora);
            }
        } else {
            libro.posicionParaActualizar(reserva.usuarioId(), reserva.ticker())
                .ifPresent(p -> libro.guardar(p.reservar(pendiente.negate(), ahora)));
        }
        Reserva cerrada = reserva.cerrar(ahora);
        libro.actualizar(cerrada);
        LOG.info("Reserva {} cerrada como {}", cerrada.id(), cerrada.estado());
        return cerrada;
    }

    void saldoActualizado(CuentaSaldo cuenta, String tipo, BigDecimal monto, UUID ordenId, Instant ahora) {
        saldoActualizado(cuenta, tipo, monto, ordenId, null, ahora);
    }

    void saldoActualizado(CuentaSaldo cuenta, String tipo, BigDecimal monto, UUID ordenId, UUID movimientoId,
            Instant ahora) {
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("usuarioId", cuenta.usuarioId().toString());
        datos.put("disponible", cuenta.disponible().toPlainString());
        datos.put("reservado", cuenta.reservado().toPlainString());
        datos.put("moneda", cuenta.moneda());
        datos.put("movimientoId", movimientoId == null ? null : movimientoId.toString());
        datos.put("tipoMovimiento", tipo);
        datos.put("monto", Montos.dinero(monto).toPlainString());
        datos.put("ordenId", ordenId == null ? null : ordenId.toString());
        eventos.publicar(Eventos.SALDO_ACTUALIZADO, "CuentaSaldo", cuenta.usuarioId(), datos, ahora);
    }

    /** Pedido de ms04: {@code monto} para compras (con comisión y margen), {@code cantidad} para ventas. */
    public record SolicitudReserva(UUID ordenId, UUID usuarioId, Lado lado, String ticker, String mercadoCodigo,
            BigDecimal cantidad, BigDecimal monto) {
    }

    /** {@code disponible} y {@code requerido} en USD (compra) o en acciones (venta). */
    public record Validacion(boolean suficiente, BigDecimal disponible, BigDecimal requerido) {
    }
}
