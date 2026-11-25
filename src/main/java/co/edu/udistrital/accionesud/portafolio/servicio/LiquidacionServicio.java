package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Lado;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.dominio.PygRealizada;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoInvalidoException;
import co.edu.udistrital.accionesud.portafolio.eventos.EventoRecibido;
import co.edu.udistrital.accionesud.portafolio.eventos.Eventos;
import co.edu.udistrital.accionesud.portafolio.fondo.FondoAccionesUd;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.pagos.PagosNoDisponiblesException;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Liquidación y compensación de la saga (S4-08 · HU-24 · HU-26). Cada evento se anota en
 * {@code inbox} en la misma transacción que su efecto, y cada ejecución deja un movimiento
 * con referencia única ({@code EJEC:<ejecucionId>}): una entrega repetida no mueve dinero
 * dos veces.
 *
 * <ul>
 *   <li>{@code OrdenEjecucionParcial} / {@code OrdenEjecutada}: liquida exactamente la porción
 *       ejecutada (valor, comisión, posición). La última libera el sobrante de la reserva.</li>
 *   <li>{@code OrdenRechazada} / {@code OrdenCancelada}: libera lo que quede reservado.</li>
 *   <li>{@code TransferenciaRechazada} (ms05): Alpaca rechazó la transferencia de un depósito o
 *       retiro; se registra el movimiento inverso ({@code REVERSO:<movimientoId>}) para que el
 *       saldo interno vuelva a cuadrar con el broker.</li>
 * </ul>
 */
@Service
public class LiquidacionServicio {

    public static final String ORDEN_EJECUTADA = "OrdenEjecutada";
    public static final String ORDEN_EJECUCION_PARCIAL = "OrdenEjecucionParcial";
    public static final String ORDEN_RECHAZADA = "OrdenRechazada";
    public static final String ORDEN_CANCELADA = "OrdenCancelada";
    public static final String TRANSFERENCIA_RECHAZADA = "TransferenciaRechazada";

    private static final Logger LOG = LoggerFactory.getLogger(LiquidacionServicio.class);
    private static final String USUARIO_ID = "usuarioId";
    private static final String ORDEN_ID = "ordenId";

    private final LibroContable libro;
    private final ReservasServicio reservas;
    private final ComisionesServicio comisiones;
    private final Eventos eventos;
    private final FondoAccionesUd fondo;
    private final Clock reloj;
    private final PasarelaPagos pagos;

    public LiquidacionServicio(LibroContable libro, ReservasServicio reservas, ComisionesServicio comisiones,
            Eventos eventos, FondoAccionesUd fondo, Clock reloj, PasarelaPagos pagos) {
        this.libro = libro;
        this.reservas = reservas;
        this.comisiones = comisiones;
        this.eventos = eventos;
        this.fondo = fondo;
        this.reloj = reloj;
        this.pagos = pagos;
    }

    /** Resultado del procesamiento, para el log. */
    public enum Resultado {
        APLICADO,
        REPETIDO,
        IGNORADO
    }

    @Transactional
    public Resultado procesar(EventoRecibido evento) {
        Instant ahora = reloj.instant();
        if (!libro.registrarInbox(evento.eventId(), evento.tipo(), ahora)) {
            return Resultado.REPETIDO;
        }
        return switch (evento.tipo()) {
            case ORDEN_EJECUTADA -> liquidar(evento, true, ahora);
            case ORDEN_EJECUCION_PARCIAL -> liquidar(evento, false, ahora);
            case ORDEN_RECHAZADA, ORDEN_CANCELADA -> compensar(evento, ahora);
            case TRANSFERENCIA_RECHAZADA -> revertirFondos(evento, ahora);
            default -> Resultado.IGNORADO;
        };
    }

    private Resultado compensar(EventoRecibido evento, Instant ahora) {
        Reserva reserva = reservaDe(evento);
        if (reserva == null) {
            LOG.info("{} de la orden {} sin reserva en ms06; nada que liberar", evento.tipo(),
                evento.textoOpcional(ORDEN_ID));
            return Resultado.IGNORADO;
        }
        reservas.cerrar(reserva, ahora);
        return Resultado.APLICADO;
    }

    /**
     * Compensación de la saga de fondos. El saldo puede quedar negativo si el usuario ya usó
     * el dinero: se registra igual (el dinero nunca llegó al broker) y queda en el log.
     */
    private Resultado revertirFondos(EventoRecibido e, Instant ahora) {
        UUID movimientoId = e.uuid("movimientoId");
        UUID usuarioId = e.uuid(USUARIO_ID);
        String referencia = "REVERSO:" + movimientoId;
        if (libro.existeReferencia(referencia)) {
            LOG.info("El movimiento {} ya estaba revertido", movimientoId);
            return Resultado.IGNORADO;
        }
        Movimiento original = libro.movimiento(usuarioId, movimientoId).orElseThrow(() ->
            new EventoInvalidoException("el movimiento " + movimientoId + " no existe para el usuario " + usuarioId));
        if (original.tipo() != TipoMovimiento.DEPOSITO && original.tipo() != TipoMovimiento.RETIRO) {
            throw new EventoInvalidoException("el movimiento " + movimientoId + " no es un depósito ni un retiro");
        }
        String motivo = e.textoOpcional("motivo");
        revertir(original, original.monto().abs(), referencia, motivo, ahora);
        devolverATarjeta(original, motivo);
        return Resultado.APLICADO;
    }

    /**
     * Revierte {@code monto} (todo o parte) de un depósito o un retiro con un movimiento
     * REVERSO_DEPOSITO o REVERSO_RETIRO y la {@code referencia} dada (única: un reintento no lo
     * repite). El saldo puede quedar negativo si el usuario ya usó el dinero: se registra igual.
     * Lo usan el rechazo del custodio y los reversos de Stripe (contracargo, reembolso fallido).
     */
    public Movimiento revertir(Movimiento original, BigDecimal monto, String referencia, String motivo,
            Instant ahora) {
        UUID usuarioId = original.usuarioId();
        TipoMovimiento tipo = original.tipo() == TipoMovimiento.DEPOSITO
            ? TipoMovimiento.REVERSO_DEPOSITO : TipoMovimiento.REVERSO_RETIRO;
        // El depósito sumó: su reverso resta. El retiro restó: su reverso suma.
        BigDecimal delta = original.tipo() == TipoMovimiento.DEPOSITO ? monto.negate() : monto;
        CuentaSaldo despues = libro.cuentaParaActualizar(usuarioId, ahora).mover(delta, BigDecimal.ZERO, ahora);
        if (despues.disponible().signum() < 0) {
            LOG.warn("El reverso de {} deja al usuario {} con saldo disponible de USD {}", original.id(), usuarioId,
                despues.disponible());
        }
        libro.guardar(despues);
        Movimiento reverso = new Movimiento(UUID.randomUUID(), usuarioId, tipo, null, null, delta, null, null, null,
            referencia, ahora);
        libro.insertar(reverso);
        reservas.saldoActualizado(despues, tipo.name(), delta, null, reverso.id(), ahora);
        LOG.warn("{} de USD {} revertido (USD {}): {}", original.tipo(), original.monto().abs(), monto, motivo);
        return reverso;
    }

    /**
     * Un depósito pagado con Stripe que el custodio no aceptó: además del reverso, el pago
     * vuelve a la tarjeta. Si ms11 no responde queda en el log (el reverso ya se hizo) y se
     * devuelve a mano desde el Dashboard de Stripe.
     */
    private void devolverATarjeta(Movimiento original, String motivo) {
        String referencia = original.referencia();
        if (original.tipo() != TipoMovimiento.DEPOSITO || referencia == null
                || !referencia.startsWith(FondosServicio.PREFIJO_STRIPE)) {
            return;
        }
        UUID depositoId = UUID.fromString(referencia.substring(FondosServicio.PREFIJO_STRIPE.length()));
        try {
            pagos.devolverDeposito(original.usuarioId(), depositoId, motivo == null ? null
                : motivo.substring(0, Math.min(motivo.length(), 60)));
        } catch (PagosNoDisponiblesException ex) {
            LOG.error("No se pudo devolver a la tarjeta el depósito {} de Stripe; devuélvalo desde el Dashboard",
                depositoId, ex);
        }
    }

    private Resultado liquidar(EventoRecibido e, boolean ultima, Instant ahora) {
        Reserva reserva = reservaDe(e);
        if (reserva == null) {
            throw new EventoInvalidoException("la orden " + e.textoOpcional(ORDEN_ID) + " no tiene reserva en ms06");
        }
        Ejecucion ejecucion = Ejecucion.de(e, reserva);
        String referencia = "EJEC:" + ejecucion.ejecucionId();
        if (libro.existeReferencia(referencia)) {
            LOG.info("Ejecución {} ya liquidada", ejecucion.ejecucionId());
        } else if (ejecucion.cantidad().signum() > 0) {
            reserva = ejecucion.lado() == Lado.COMPRA
                ? liquidarCompra(ejecucion, reserva, referencia, ahora)
                : liquidarVenta(ejecucion, reserva, referencia, ahora);
            libro.actualizar(reserva);
        }
        if (ultima || ejecucion.sinPendiente()) {
            reservas.cerrar(reserva, ahora);
        }
        return Resultado.APLICADO;
    }

    private Reserva liquidarCompra(Ejecucion x, Reserva reserva, String referencia, Instant ahora) {
        BigDecimal valor = Montos.dinero(x.cantidad().multiply(x.precio()));
        ComisionCobrada comision = comisiones.calcular(x.mercadoCodigo(), valor, x.comisionistaId(), ahora);
        BigDecimal costo = valor.add(comision.total());

        CuentaSaldo cuenta = libro.cuentaParaActualizar(x.usuarioId(), ahora);
        BigDecimal cubre = Montos.dinero(costo.min(reserva.pendiente()).min(cuenta.reservado()));
        CuentaSaldo despues = cuenta.mover(cubre.subtract(costo), cubre.negate(), ahora);
        if (despues.disponible().signum() < 0) {
            // El precio real superó el margen reservado; el broker ya ejecutó, así que se registra.
            LOG.error("Sobregiro de USD {} del usuario {} en la orden {}", despues.disponible(), x.usuarioId(),
                x.ordenId());
        }
        libro.guardar(despues);

        Posicion posicion = libro.posicionParaActualizar(x.usuarioId(), x.ticker())
            .orElseGet(() -> Posicion.nueva(x.usuarioId(), x.ticker(), x.mercadoCodigo(), ahora))
            .comprar(x.cantidad(), x.precio(), ahora);
        libro.guardar(posicion);

        Movimiento movimiento = movimiento(TipoMovimiento.COMPRA, x, reserva, costo.negate(), referencia, ahora);
        libro.insertarComision(movimiento.id(), comision);
        fondo.acreditar(movimiento, comision, ahora);
        publicarLiquidacion(x, movimiento, despues, posicion, comision, null, ahora);
        return reserva.consumir(cubre);
    }

    private Reserva liquidarVenta(Ejecucion x, Reserva reserva, String referencia, Instant ahora) {
        BigDecimal valor = Montos.dinero(x.cantidad().multiply(x.precio()));
        ComisionCobrada comision = comisiones.calcular(x.mercadoCodigo(), valor, x.comisionistaId(), ahora);
        BigDecimal ingreso = valor.subtract(comision.total());

        Posicion antes = libro.posicionParaActualizar(x.usuarioId(), x.ticker()).orElseThrow(() ->
            new EventoInvalidoException("venta de " + x.ticker() + " sin posición en ms06"));
        BigDecimal vendida = x.cantidad().min(antes.cantidad());
        Posicion posicion = antes.vender(vendida, ahora);
        libro.guardar(posicion);

        CuentaSaldo despues = libro.cuentaParaActualizar(x.usuarioId(), ahora).mover(ingreso, BigDecimal.ZERO, ahora);
        libro.guardar(despues);

        BigDecimal costoBase = Montos.dinero(vendida.multiply(antes.costoPromedio()));
        PygRealizada pyg = new PygRealizada(costoBase, ingreso, ingreso.subtract(costoBase));
        Movimiento movimiento = movimiento(TipoMovimiento.VENTA, x, reserva, ingreso, referencia, ahora);
        libro.insertarComision(movimiento.id(), comision);
        fondo.acreditar(movimiento, comision, ahora);
        libro.insertarPyg(movimiento.id(), pyg);
        publicarLiquidacion(x, movimiento, despues, posicion, comision, pyg, ahora);
        return reserva.consumir(vendida);
    }

    private Movimiento movimiento(TipoMovimiento tipo, Ejecucion x, Reserva reserva, BigDecimal monto,
            String referencia, Instant ahora) {
        Movimiento m = new Movimiento(UUID.randomUUID(), x.usuarioId(), tipo, x.ordenId(), reserva.id(),
            Montos.dinero(monto), x.ticker(), Montos.cantidad(x.cantidad()), Montos.precio(x.precio()), referencia,
            ahora);
        libro.insertar(m);
        return m;
    }

    private void publicarLiquidacion(Ejecucion x, Movimiento movimiento, CuentaSaldo cuenta, Posicion posicion,
            ComisionCobrada comision, PygRealizada pyg, Instant ahora) {
        reservas.saldoActualizado(cuenta, movimiento.tipo().name(), movimiento.monto(), x.ordenId(),
            movimiento.id(), ahora);

        Map<String, Object> portafolio = new LinkedHashMap<>();
        portafolio.put(USUARIO_ID, x.usuarioId().toString());
        portafolio.put("ticker", x.ticker());
        portafolio.put("mercadoCodigo", x.mercadoCodigo());
        portafolio.put("cantidad", posicion.cantidad().stripTrailingZeros().toPlainString());
        portafolio.put("costoPromedio", posicion.costoPromedio().toPlainString());
        portafolio.put(ORDEN_ID, x.ordenId().toString());
        portafolio.put("pygRealizada", pyg == null ? null : pyg.resultado().toPlainString());
        eventos.publicar(Eventos.PORTAFOLIO_ACTUALIZADO, "Posicion", x.usuarioId(), portafolio, ahora);

        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put(ORDEN_ID, x.ordenId().toString());
        datos.put(USUARIO_ID, x.usuarioId().toString());
        datos.put("comisionistaId", comision.comisionistaId() == null ? null : comision.comisionistaId().toString());
        datos.put("base", comision.base().toPlainString());
        datos.put("porcentaje", comision.porcentaje().toPlainString());
        datos.put("total", comision.total().toPlainString());
        datos.put("partePlataforma", comision.parteAccionesUd().toPlainString());
        datos.put("parteComisionista", comision.parteComisionista().toPlainString());
        datos.put("moneda", "USD");
        eventos.publicar(Eventos.COMISION_LIQUIDADA, "Movimiento", movimiento.id(), datos, ahora);
    }

    /** La reserva por {@code reservaId} o, si no viene, por {@code ordenId}; bloqueada. */
    private Reserva reservaDe(EventoRecibido e) {
        UUID reservaId = e.uuidOpcional("reservaId");
        if (reservaId != null) {
            return libro.reservaParaActualizar(reservaId).orElse(null);
        }
        UUID ordenId = e.uuidOpcional(ORDEN_ID);
        return ordenId == null ? null : libro.reservaDeOrden(ordenId)
            .flatMap(r -> libro.reservaParaActualizar(r.id())).orElse(null);
    }

    /** Campos de E12/E13 que usa la liquidación. */
    record Ejecucion(UUID ordenId, UUID usuarioId, UUID comisionistaId, Lado lado, String ticker,
            String mercadoCodigo, String ejecucionId, BigDecimal cantidad, BigDecimal precio,
            BigDecimal pendiente) {

        static Ejecucion de(EventoRecibido e, Reserva reserva) {
            Lado lado;
            try {
                lado = Lado.valueOf(e.texto("lado"));
            } catch (IllegalArgumentException ex) {
                throw new EventoInvalidoException("lado inválido", ex);
            }
            BigDecimal cantidad = e.decimal("cantidadEjecutada");
            BigDecimal precio = e.decimal("precioEjecucion");
            if (cantidad.signum() < 0 || precio.signum() <= 0) {
                throw new EventoInvalidoException("cantidadEjecutada o precioEjecucion inválidos");
            }
            String ejecucionId = e.textoOpcional("ejecucionId");
            String mercado = e.textoOpcional("mercadoCodigo");
            BigDecimal pendiente = e.cuerpo().path("cantidadPendiente").isMissingNode()
                ? null : e.decimal("cantidadPendiente");
            return new Ejecucion(reserva.ordenId(), reserva.usuarioId(), e.uuidOpcional("comisionistaId"), lado,
                e.texto("ticker"), mercado == null ? "*" : mercado,
                ejecucionId == null ? e.eventId().toString() : ejecucionId, cantidad, precio, pendiente);
        }

        boolean sinPendiente() {
            return pendiente != null && pendiente.signum() == 0;
        }
    }
}
