package co.edu.udistrital.accionesud.portafolio.servicio;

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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Saldo, libro de movimientos y depósitos/retiros con código de un solo uso (S4-02 ·
 * S4-10 · HU-33 · HU-34 · HU-35 · CU-22). El dinero se acredita en el libro y se publica
 * {@code FondosDepositados}/{@code FondosRetirados} para que ms05 refleje la transferencia
 * en la cuenta de Alpaca (sandbox).
 */
@Service
public class FondosServicio {

    private static final int TAMANO_MAXIMO = 100;

    private final LibroContable libro;
    private final LecturasDb02 lecturas;
    private final SegundoFactor segundoFactor;
    private final ReservasServicio reservas;
    private final Eventos eventos;
    private final TransactionTemplate transaccion;
    private final Clock reloj;
    private final LimitesFondos limites;

    public FondosServicio(LibroContable libro, LecturasDb02 lecturas, SegundoFactor segundoFactor,
            ReservasServicio reservas, Eventos eventos, TransactionTemplate transaccion, Clock reloj,
            LimitesFondos limites) {
        this.libro = libro;
        this.lecturas = lecturas;
        this.segundoFactor = segundoFactor;
        this.reservas = reservas;
        this.eventos = eventos;
        this.transaccion = transaccion;
        this.reloj = reloj;
        this.limites = limites;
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
        return new Detalle(m, libro.comisionDe(m.id()), libro.pygDe(m.id()));
    }

    /**
     * Depósito. Con la misma {@code clave} de idempotencia, un reintento devuelve el
     * movimiento ya hecho sin pedir otro código (el primero ya se consumió).
     */
    public Movimiento depositar(UUID usuarioId, BigDecimal monto, String codigo, String clave) {
        return mover(usuarioId, OperacionFondos.DEPOSITO, monto, codigo, clave);
    }

    public Movimiento retirar(UUID usuarioId, BigDecimal monto, String codigo, String clave) {
        return mover(usuarioId, OperacionFondos.RETIRO, monto, codigo, clave);
    }

    private Movimiento mover(UUID usuarioId, OperacionFondos operacion, BigDecimal monto, String codigo,
            String clave) {
        BigDecimal valor = Montos.dinero(monto);
        String referencia = clave == null || clave.isBlank() ? null
            : operacion.name() + ":" + usuarioId + ":" + clave.trim();
        if (referencia != null) {
            Optional<Movimiento> hecho = libro.movimientoPorReferencia(referencia);
            if (hecho.isPresent()) {
                return hecho.get();
            }
        }
        validarLimites(usuarioId, operacion, valor);
        if (operacion == OperacionFondos.RETIRO) {
            exigirSaldo(saldo(usuarioId), valor);
        }
        segundoFactor.verificar(usuarioId, operacion, valor, codigo);
        return transaccion.execute(estado -> registrar(usuarioId, operacion, valor, referencia));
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

    /** Movimiento con su desglose de comisión y, en las ventas, la ganancia o pérdida. */
    public record Detalle(Movimiento movimiento, Optional<ComisionCobrada> comision, Optional<PygRealizada> pyg) {
    }
}
