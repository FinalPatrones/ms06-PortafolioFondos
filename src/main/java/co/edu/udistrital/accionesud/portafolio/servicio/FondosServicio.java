package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.custodio.Custodio;
import co.edu.udistrital.accionesud.portafolio.custodio.Custodio.EstadoTransferencia;
import co.edu.udistrital.accionesud.portafolio.custodio.CustodioNoDisponibleException;
import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.Movimiento.TipoMovimiento;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.dominio.PygRealizada;
import co.edu.udistrital.accionesud.portafolio.eventos.Eventos;
import co.edu.udistrital.accionesud.portafolio.libro.LecturasDb02;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable.FondosDelDia;
import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import co.edu.udistrital.accionesud.portafolio.otp.SegundoFactor;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.CheckoutDeposito;
import co.edu.udistrital.accionesud.portafolio.pagos.PasarelaPagos.EstadoDeposito;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Saldo, libro de movimientos y depósitos/retiros con código de un solo uso (S4-02 ·
 * S4-10 · HU-33 · HU-34 · HU-35 · CU-22). El dinero se acredita en el libro y se publica
 * {@code FondosDepositados}/{@code FondosRetirados} para que ms05 refleje la transferencia
 * en la cuenta de Alpaca (sandbox). Los depósitos se pagan con tarjeta en Stripe (ms11) y los
 * retiros salen por transferencia del custodio; solo se puede retirar lo que Alpaca ya liquidó.
 */
@Service
public class FondosServicio {

    /** Referencia del movimiento DEPOSITO de un pago de Stripe: {@code STRIPE:<depositoId de ms11>}. */
    public static final String PREFIJO_STRIPE = "STRIPE:";

    private static final int TAMANO_MAXIMO = 100;
    /**
     * Depósitos que se revisan contra el custodio: los de estos días. Uno más viejo ya se
     * liquidó (Alpaca tarda de minutos a un par de días hábiles) o se rechazó y se revirtió.
     */
    static final Duration VENTANA_LIQUIDACION = Duration.ofDays(10);
    /** ms05 acepta hasta 50 movimientos por consulta. */
    private static final int MAX_DEPOSITOS = 50;

    private final LibroContable libro;
    private final LecturasDb02 lecturas;
    private final SegundoFactor segundoFactor;
    private final ReservasServicio reservas;
    private final Eventos eventos;
    private final TransactionTemplate transaccion;
    private final Clock reloj;
    private final LimitesFondos limites;
    private final PasarelaPagos pagos;
    private final LiquidacionServicio liquidacion;
    private final Custodio custodio;

    public FondosServicio(LibroContable libro, LecturasDb02 lecturas, SegundoFactor segundoFactor,
            ReservasServicio reservas, Eventos eventos, TransactionTemplate transaccion, Clock reloj,
            LimitesFondos limites, PasarelaPagos pagos, LiquidacionServicio liquidacion, Custodio custodio) {
        this.libro = libro;
        this.lecturas = lecturas;
        this.segundoFactor = segundoFactor;
        this.reservas = reservas;
        this.eventos = eventos;
        this.transaccion = transaccion;
        this.reloj = reloj;
        this.limites = limites;
        this.pagos = pagos;
        this.liquidacion = liquidacion;
        this.custodio = custodio;
    }

    public CuentaSaldo saldo(UUID usuarioId) {
        return libro.cuenta(usuarioId).orElseGet(() -> CuentaSaldo.vacia(usuarioId, reloj.instant()));
    }

    public List<Movimiento> movimientos(UUID usuarioId, TipoMovimiento tipo, String ticker, Instant desde,
            Instant hasta, int pagina, int tamano) {
        int limite = Math.max(1, Math.min(tamano, TAMANO_MAXIMO));
        String simbolo = ticker == null || ticker.isBlank() ? null : ticker.trim().toUpperCase(Locale.ROOT);
        return lecturas.movimientos(usuarioId, tipo, simbolo, desde, hasta, limite, Math.max(0, pagina) * limite);
    }

    public Detalle detalle(UUID usuarioId, UUID movimientoId) {
        Movimiento m = libro.movimiento(usuarioId, movimientoId).orElseThrow(() ->
            new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO, "El movimiento no existe"));
        return new Detalle(m, libro.comisionDe(m.id()), libro.pygDe(m.id()), estadoTransferencia(m));
    }

    /**
     * El depósito con código quedó reemplazado por Stripe Checkout: el dinero tiene que
     * entrar de verdad antes de acreditarse.
     */
    public Movimiento depositar(UUID usuarioId, BigDecimal monto, String codigo, String clave) {
        throw new OperacionRechazadaException(OperacionRechazadaException.DEPOSITO_POR_STRIPE,
            "Los depósitos se pagan con tarjeta en Stripe: use POST /fondos/depositos/checkout");
    }

    /**
     * Abre el pago de un depósito en Stripe Checkout. Valida antes los límites del custodio,
     * para no cobrar algo que Alpaca rechazaría. El saldo se acredita cuando Stripe confirma el
     * pago ({@link #acreditarDeposito}), no aquí.
     */
    public CheckoutDeposito checkoutDeposito(UUID usuarioId, BigDecimal monto) {
        BigDecimal valor = Montos.dinero(monto);
        validarLimites(usuarioId, OperacionFondos.DEPOSITO, valor);
        return pagos.crearCheckout(usuarioId, valor);
    }

    /** Estado del depósito en Stripe y si ya está acreditado en el libro (pantalla de regreso). */
    public EstadoDepositoVista estadoDeposito(UUID usuarioId, UUID depositoId) {
        EstadoDeposito estado = pagos.consultar(usuarioId, depositoId);
        return new EstadoDepositoVista(estado, libro.existeReferencia(PREFIJO_STRIPE + depositoId));
    }

    /**
     * Cuánto se puede retirar ya: el saldo disponible menos lo depositado que Alpaca aún no
     * liquida (Alpaca rechazaría la transferencia de salida de ese dinero). El saldo sí sirve
     * para comprar de inmediato; solo el retiro espera.
     *
     * @throws CustodioNoDisponibleException si ms05 no responde
     */
    public Retirable retirable(UUID usuarioId) {
        BigDecimal disponible = saldo(usuarioId).disponible();
        List<Movimiento> depositos = libro.movimientosDesde(usuarioId, TipoMovimiento.DEPOSITO,
            reloj.instant().minus(VENTANA_LIQUIDACION), MAX_DEPOSITOS);
        BigDecimal enLiquidacion = BigDecimal.ZERO;
        if (!depositos.isEmpty()) {
            Map<UUID, EstadoTransferencia> estados = custodio.estados(depositos.stream().map(Movimiento::id).toList());
            for (Movimiento d : depositos) {
                EstadoTransferencia e = estados.get(d.id());
                // Sin registro en ms05 (el evento va en camino): aún no está liquidado. Uno
                // rechazado ya se revirtió (o se revertirá) en el saldo: no se cuenta.
                if (e == null || !(e.liquidada() || e.rechazada())) {
                    enLiquidacion = enLiquidacion.add(d.monto());
                }
            }
        }
        BigDecimal pendiente = Montos.dinero(enLiquidacion.min(disponible.max(BigDecimal.ZERO)));
        return new Retirable(disponible, Montos.dinero(disponible.subtract(pendiente).max(BigDecimal.ZERO)),
            pendiente);
    }

    /**
     * Lo que se valida de un retiro antes de pedir el código y otra vez antes de comprobarlo:
     * límites del custodio, saldo y que el dinero ya esté liquidado en Alpaca.
     */
    public void validarRetiro(UUID usuarioId, BigDecimal monto) {
        BigDecimal valor = Montos.dinero(monto);
        validarLimites(usuarioId, OperacionFondos.RETIRO, valor);
        exigirSaldo(saldo(usuarioId), valor);
        Retirable r = retirable(usuarioId);
        if (valor.compareTo(r.retirable()) > 0) {
            throw new OperacionRechazadaException(OperacionRechazadaException.FONDOS_EN_LIQUIDACION,
                "Puede retirar hasta USD " + r.retirable().toPlainString() + " por ahora: USD "
                    + r.enLiquidacion().toPlainString() + " de sus depósitos recientes aún se están confirmando "
                    + "con el bróker. Inténtelo más tarde.");
        }
    }

    /**
     * Estado de la transferencia de un depósito o retiro en el custodio, para el detalle del
     * movimiento. null si no aplica o ms05 no responde (es solo informativo).
     */
    private String estadoTransferencia(Movimiento m) {
        if (m.tipo() != TipoMovimiento.DEPOSITO && m.tipo() != TipoMovimiento.RETIRO) {
            return null;
        }
        try {
            EstadoTransferencia e = custodio.estados(List.of(m.id())).get(m.id());
            if (e != null) {
                return e.estado();
            }
        } catch (CustodioNoDisponibleException ex) {
            return null;
        }
        // Reciente y ms05 aún no lo registró: va en camino. Uno viejo es anterior a ms05.
        return m.ocurridoEn().isAfter(reloj.instant().minus(VENTANA_LIQUIDACION)) ? EstadoTransferencia.PENDIENTE
            : null;
    }

    /**
     * ms11 avisa que Stripe confirmó el pago. Idempotente por el depósito (referencia
     * {@code STRIPE:<depositoId>}): un reintento del webhook no acredita dos veces. Si el
     * custodio no lo aceptaría (otro depósito hoy) lanza LIMITE_* y ms11 devuelve el pago.
     */
    public Acreditacion acreditarDeposito(UUID depositoId, UUID usuarioId, BigDecimal monto) {
        String referencia = PREFIJO_STRIPE + depositoId;
        Optional<Movimiento> hecho = libro.movimientoPorReferencia(referencia);
        if (hecho.isPresent()) {
            return new Acreditacion(hecho.get(), false);
        }
        BigDecimal valor = Montos.dinero(monto);
        validarLimites(usuarioId, OperacionFondos.DEPOSITO, valor);
        try {
            return new Acreditacion(transaccion.execute(estado ->
                registrar(usuarioId, OperacionFondos.DEPOSITO, valor, referencia)), true);
        } catch (DuplicateKeyException carrera) {
            return new Acreditacion(libro.movimientoPorReferencia(referencia).orElseThrow(() -> carrera), false);
        }
    }

    /**
     * Reverso pedido por ms11: un contracargo o un reembolso hecho desde Stripe (depósito) o
     * un reembolso a la tarjeta que falló (retiro). Idempotente por {@code referencia}; el
     * monto no pasa del movimiento original.
     */
    public Movimiento revertirPorPago(UUID usuarioId, TipoMovimiento tipo, UUID depositoId, UUID movimientoId,
            BigDecimal monto, String referencia, String motivo) {
        return transaccion.execute(estado -> {
            Optional<Movimiento> hecho = libro.movimientoPorReferencia(referencia);
            if (hecho.isPresent()) {
                return hecho.get();
            }
            Optional<Movimiento> original = tipo == TipoMovimiento.DEPOSITO
                ? libro.movimientoPorReferencia(PREFIJO_STRIPE + depositoId)
                    .filter(m -> m.usuarioId().equals(usuarioId))
                : libro.movimiento(usuarioId, movimientoId).filter(m -> m.tipo() == TipoMovimiento.RETIRO);
            Movimiento m = original.orElseThrow(() -> new OperacionRechazadaException(
                OperacionRechazadaException.NO_ENCONTRADO, "No hay un " + tipo + " que revertir"));
            BigDecimal valor = Montos.dinero(monto).min(m.monto().abs());
            return liquidacion.revertir(m, valor, referencia, motivo, reloj.instant());
        });
    }

    /**
     * Retiro con código. Sale completo por transferencia del custodio ({@code FondosRetirados}
     * → ms05 → Alpaca → banco del usuario). Solo se acepta lo ya liquidado en Alpaca, para que
     * Alpaca no lo rechace después.
     */
    public Movimiento retirar(UUID usuarioId, BigDecimal monto, String codigo, String clave) {
        BigDecimal valor = Montos.dinero(monto);
        String referencia = clave == null || clave.isBlank() ? null
            : OperacionFondos.RETIRO.name() + ":" + usuarioId + ":" + clave.trim();
        if (referencia != null) {
            Optional<Movimiento> hecho = libro.movimientoPorReferencia(referencia);
            if (hecho.isPresent()) {
                return hecho.get();
            }
        }
        validarRetiro(usuarioId, valor);
        segundoFactor.verificar(usuarioId, OperacionFondos.RETIRO, valor, codigo);
        return transaccion.execute(estado ->
            registrar(usuarioId, OperacionFondos.RETIRO, valor, referencia));
    }

    private Movimiento registrar(UUID usuarioId, OperacionFondos operacion, BigDecimal valor, String referencia) {
        Instant ahora = reloj.instant();
        CuentaSaldo cuenta = libro.cuentaParaActualizar(usuarioId, ahora);
        boolean deposito = operacion == OperacionFondos.DEPOSITO;
        if (!deposito) {
            exigirSaldo(cuenta, valor);
        }
        BigDecimal conSigno = deposito ? valor : valor.negate();
        CuentaSaldo despues = cuenta.mover(conSigno, BigDecimal.ZERO, ahora);
        libro.guardar(despues);
        Movimiento m = new Movimiento(UUID.randomUUID(), usuarioId,
            deposito ? TipoMovimiento.DEPOSITO : TipoMovimiento.RETIRO, null, null, conSigno, null, null, null,
            referencia, ahora);
        libro.insertar(m);

        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("usuarioId", usuarioId.toString());
        datos.put("movimientoId", m.id().toString());
        datos.put("monto", valor.toPlainString());
        datos.put("moneda", despues.moneda());
        eventos.publicar(deposito ? Eventos.FONDOS_DEPOSITADOS : Eventos.FONDOS_RETIRADOS, "Movimiento", m.id(),
            datos, ahora);
        reservas.saldoActualizado(despues, m.tipo().name(), conSigno, null, m.id(), ahora);
        return m;
    }

    /**
     * Límites del custodio (Alpaca): si ms06 acreditara algo que Alpaca va a rechazar, el saldo
     * interno quedaría sin dinero en el broker. Se valida al pedir el código (para no enviarlo en
     * vano) y otra vez al confirmar.
     */
    public void validarLimites(UUID usuarioId, OperacionFondos operacion, BigDecimal monto) {
        BigDecimal valor = Montos.dinero(monto);
        LimitesFondos.Ventana dia = limites.ventana(reloj.instant());
        TipoMovimiento tipo = operacion == OperacionFondos.DEPOSITO ? TipoMovimiento.DEPOSITO : TipoMovimiento.RETIRO;
        String que = operacion == OperacionFondos.DEPOSITO ? "depósito" : "retiro";
        String fecha = dia.habil().format(DateTimeFormatter.ISO_LOCAL_DATE);
        FondosDelDia hechos = libro.fondosEnVentana(usuarioId, tipo, dia.desde(), dia.hasta());
        if (limites.operacionesPorDia() > 0 && hechos.cantidad() >= limites.operacionesPorDia()) {
            throw new OperacionRechazadaException(OperacionRechazadaException.LIMITE_OPERACIONES,
                "El custodio acepta " + limites.operacionesPorDia() + " " + que + " por día hábil y ya hizo "
                    + hechos.cantidad() + " el " + fecha + ". Podrá hacer otro el siguiente día hábil.");
        }
        BigDecimal tope = limites.limiteDiario();
        if (tope.signum() > 0 && hechos.total().add(valor).compareTo(tope) > 0) {
            BigDecimal restante = tope.subtract(hechos.total()).max(BigDecimal.ZERO);
            throw new OperacionRechazadaException(OperacionRechazadaException.LIMITE_DIARIO,
                "El custodio acepta hasta USD " + tope.toPlainString() + " de " + que + " por día hábil; hoy ("
                    + fecha + ") le quedan USD " + Montos.dinero(restante).toPlainString() + ".");
        }
    }

    private static void exigirSaldo(CuentaSaldo cuenta, BigDecimal valor) {
        if (cuenta.disponible().compareTo(valor) < 0) {
            throw new OperacionRechazadaException(OperacionRechazadaException.FONDOS_INSUFICIENTES,
                "Saldo disponible insuficiente: USD " + cuenta.disponible());
        }
    }

    /** Resultado de acreditar un depósito; {@code nuevo} es false si ya estaba acreditado. */
    public record Acreditacion(Movimiento movimiento, boolean nuevo) {
    }

    /** Depósito de Stripe con su acreditación en el libro. */
    public record EstadoDepositoVista(EstadoDeposito deposito, boolean acreditado) {
    }

    /**
     * Lo que se puede retirar ya ({@code retirable}) y lo que espera a que Alpaca liquide los
     * depósitos recientes ({@code enLiquidacion}).
     */
    public record Retirable(BigDecimal disponible, BigDecimal retirable, BigDecimal enLiquidacion) {
    }

    /**
     * Movimiento con su desglose de comisión, en las ventas la ganancia o pérdida y, en
     * depósitos y retiros, el estado de su transferencia en el custodio (PENDIENTE, ENVIADA,
     * COMPLETADA o RECHAZADA; null si no aplica o no se sabe).
     */
    public record Detalle(Movimiento movimiento, Optional<ComisionCobrada> comision, Optional<PygRealizada> pyg,
            String transferencia) {
    }
}
