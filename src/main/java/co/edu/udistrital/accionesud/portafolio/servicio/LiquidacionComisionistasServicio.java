package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.eventos.Eventos;
import co.edu.udistrital.accionesud.portafolio.liquidaciones.LiquidacionesComisionistas;
import co.edu.udistrital.accionesud.portafolio.liquidaciones.LiquidacionesComisionistas.ComisionComisionista;
import co.edu.udistrital.accionesud.portafolio.liquidaciones.LiquidacionesComisionistas.Liquidacion;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Liquidación de comisionistas (HU-66 · RF-54 · CU-31). El administrador cierra el periodo
 * hasta una fecha, ve lo que se le debe a cada comisionista con el detalle por cliente y por
 * orden, y registra el pago (fecha y referencia). Las fechas son días UTC, como en el fondo.
 * El comisionista consulta lo suyo: lo pendiente, sus liquidaciones y el detalle de cada una.
 * Cada pago publica {@code ComisionistaLiquidado} por el outbox (ms08 le avisa, ms09 lo audita).
 */
@Service
public class LiquidacionComisionistasServicio {

    public static final String SIN_COMISIONES_PENDIENTES = "SIN_COMISIONES_PENDIENTES";
    public static final String TOTAL_DESACTUALIZADO = "TOTAL_DESACTUALIZADO";
    public static final String REFERENCIA_REPETIDA = "REFERENCIA_REPETIDA";
    private static final int REFERENCIA_MINIMA = 3;
    private static final int REFERENCIA_MAXIMA = 100;
    private static final int NOTAS_MAXIMA = 500;

    private final LiquidacionesComisionistas repositorio;
    private final Eventos eventos;
    private final Clock reloj;

    public LiquidacionComisionistasServicio(LiquidacionesComisionistas repositorio, Eventos eventos, Clock reloj) {
        this.repositorio = repositorio;
        this.eventos = eventos;
        this.reloj = reloj;
    }

    /** Lo que se debe a cada comisionista por lo ocurrido hasta el día {@code hasta} (incluido). */
    @Transactional(readOnly = true)
    public CierrePeriodo pendientes(LocalDate hasta) {
        LocalDate dia = hasta == null ? hoy() : hasta;
        List<ComisionComisionista> filas = repositorio.pendientes(finDe(dia));
        List<PendienteComisionista> porComisionista = agrupar(filas, ComisionComisionista::comisionistaId)
            .entrySet().stream().map(e -> pendiente(e.getKey(), e.getValue()))
            .sorted(Comparator.comparing(PendienteComisionista::total).reversed()
                .thenComparing(p -> p.comisionistaId().toString()))
            .toList();
        return new CierrePeriodo(dia, suma(filas), filas.size(), porComisionista);
    }

    /**
     * Registra el pago de todas las comisiones pendientes del comisionista hasta {@code hasta}.
     * Si se manda {@code totalEsperado} (lo que vio el administrador) y no coincide, no se
     * registra nada: entró o se pagó algo entre la consulta y el registro.
     */
    @Transactional
    public DetalleLiquidacion registrar(Registro r, UUID administrador) {
        validar(r);
        List<ComisionComisionista> filas = repositorio.pendientesParaLiquidar(r.comisionistaId(), finDe(r.hasta()));
        if (filas.isEmpty()) {
            throw new OperacionRechazadaException(SIN_COMISIONES_PENDIENTES,
                "El comisionista no tiene comisiones pendientes hasta " + r.hasta());
        }
        BigDecimal total = suma(filas);
        if (r.totalEsperado() != null && r.totalEsperado().compareTo(total) != 0) {
            throw new OperacionRechazadaException(TOTAL_DESACTUALIZADO, "El total pendiente cambió a " + total
                + "; vuelve a consultar el cierre antes de registrar el pago");
        }
        LocalDate desde = filas.get(0).ocurridoEn().atZone(ZoneOffset.UTC).toLocalDate();
        Liquidacion l = new Liquidacion(UUID.randomUUID(), r.comisionistaId(), desde, r.hasta(), total,
            filas.size(), r.fechaPago(), r.referencia().strip(), notas(r.notas()), administrador, reloj.instant());
        try {
            repositorio.guardar(l);
        } catch (DuplicateKeyException e) {
            throw new OperacionRechazadaException(REFERENCIA_REPETIDA,
                "Ya hay una liquidación de este comisionista con la referencia " + l.referencia(), e);
        }
        repositorio.asignar(l.id(), filas.stream().map(ComisionComisionista::movimientoId).toList());
        publicar(l);
        return new DetalleLiquidacion(l, clientes(filas));
    }

    /** Lo que se le debe al comisionista hasta {@code hasta} (por defecto hoy), aún sin pagar. */
    @Transactional(readOnly = true)
    public PendientePropio pendienteDe(UUID comisionista, LocalDate hasta) {
        LocalDate dia = hasta == null ? hoy() : hasta;
        List<ComisionComisionista> filas = repositorio.pendientesDe(comisionista, finDe(dia));
        return new PendientePropio(dia, suma(filas), filas.size(),
            filas.isEmpty() ? null : filas.get(0).ocurridoEn(),
            filas.isEmpty() ? null : filas.get(filas.size() - 1).ocurridoEn(), clientes(filas));
    }

    /** Una liquidación del comisionista; si es de otro, responde como si no existiera. */
    @Transactional(readOnly = true)
    public DetalleLiquidacion detalleDe(UUID id, UUID comisionista) {
        DetalleLiquidacion d = detalle(id);
        if (!d.liquidacion().comisionistaId().equals(comisionista)) {
            throw new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO,
                "No existe la liquidación");
        }
        return d;
    }

    /** E-nuevo {@code ComisionistaLiquidado}: va en la misma transacción que el pago. */
    private void publicar(Liquidacion l) {
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("liquidacionId", l.id().toString());
        datos.put("usuarioId", l.comisionistaId().toString());
        datos.put("comisionistaId", l.comisionistaId().toString());
        datos.put("total", l.total().toPlainString());
        datos.put("moneda", "USD");
        datos.put("comisiones", l.comisiones());
        datos.put("periodoDesde", l.periodoDesde().toString());
        datos.put("periodoHasta", l.periodoHasta().toString());
        datos.put("fechaPago", l.fechaPago().toString());
        datos.put("referencia", l.referencia());
        eventos.publicar(Eventos.COMISIONISTA_LIQUIDADO, "LiquidacionComisionista", l.id(), datos, l.liquidadaEn());
    }

    @Transactional(readOnly = true)
    public List<Liquidacion> historial(UUID comisionista, int limite, int desplazamiento) {
        return repositorio.historial(comisionista, limite, desplazamiento);
    }

    @Transactional(readOnly = true)
    public long contar(UUID comisionista) {
        return repositorio.contar(comisionista);
    }

    @Transactional(readOnly = true)
    public DetalleLiquidacion detalle(UUID id) {
        Liquidacion l = repositorio.buscar(id).stream().findFirst().orElseThrow(() ->
            new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO, "No existe la liquidación"));
        return new DetalleLiquidacion(l, clientes(repositorio.comisionesDe(id)));
    }

    private void validar(Registro r) {
        String problema = problemaDeForma(r);
        if (problema != null) {
            throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS, problema);
        }
        if (r.hasta().isAfter(hoy())) {
            problema = "El periodo no puede cerrar en el futuro";
        } else if (r.fechaPago().isAfter(hoy().plusDays(1))) {
            problema = "La fecha de pago no puede estar en el futuro";
        }
        if (problema != null) {
            throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS, problema);
        }
    }

    /** Campos obligatorios y longitudes; null si están bien. */
    private static String problemaDeForma(Registro r) {
        if (r.comisionistaId() == null || r.hasta() == null || r.fechaPago() == null) {
            return "comisionistaId, hasta y fechaPago son obligatorios";
        }
        return problemaDeLongitud(r);
    }

    private static String problemaDeLongitud(Registro r) {
        String referencia = r.referencia() == null ? "" : r.referencia().strip();
        String problema = null;
        if (referencia.length() < REFERENCIA_MINIMA || referencia.length() > REFERENCIA_MAXIMA) {
            problema = "La referencia del pago debe tener entre 3 y 100 caracteres";
        } else if (r.notas() != null && r.notas().strip().length() > NOTAS_MAXIMA) {
            problema = "Las notas no pueden pasar de 500 caracteres";
        } else if (r.totalEsperado() != null && r.totalEsperado().signum() <= 0) {
            problema = "totalEsperado debe ser mayor que cero";
        }
        return problema;
    }

    private static String notas(String notas) {
        return notas == null || notas.isBlank() ? null : notas.strip();
    }

    private LocalDate hoy() {
        return LocalDate.now(reloj.withZone(ZoneOffset.UTC));
    }

    private static Instant finDe(LocalDate dia) {
        return dia.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private static BigDecimal suma(List<ComisionComisionista> filas) {
        return filas.stream().map(ComisionComisionista::parteComisionista)
            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
    }

    private static <K> Map<K, List<ComisionComisionista>> agrupar(List<ComisionComisionista> filas,
            Function<ComisionComisionista, K> clave) {
        return filas.stream().collect(Collectors.groupingBy(clave, LinkedHashMap::new, Collectors.toList()));
    }

    private static PendienteComisionista pendiente(UUID comisionista, List<ComisionComisionista> filas) {
        return new PendienteComisionista(comisionista, suma(filas), filas.size(),
            filas.get(0).ocurridoEn(), filas.get(filas.size() - 1).ocurridoEn(), clientes(filas));
    }

    private static List<ClienteComision> clientes(List<ComisionComisionista> filas) {
        return agrupar(filas, ComisionComisionista::clienteId).entrySet().stream()
            .map(e -> new ClienteComision(e.getKey(), suma(e.getValue()), e.getValue().size(), ordenes(e.getValue())))
            .sorted(Comparator.comparing(ClienteComision::total).reversed()
                .thenComparing(c -> c.clienteId().toString()))
            .toList();
    }

    /** Suma las ejecuciones de cada orden (una orden parcial cobra comisión en cada una). */
    private static List<OrdenComision> ordenes(List<ComisionComisionista> filas) {
        return agrupar(filas, f -> f.ordenId() == null ? f.movimientoId() : f.ordenId()).values().stream()
            .map(LiquidacionComisionistasServicio::orden)
            .sorted(Comparator.comparing(OrdenComision::ultimaEjecucion).reversed())
            .toList();
    }

    private static OrdenComision orden(List<ComisionComisionista> ejecuciones) {
        ComisionComisionista ultima = ejecuciones.get(ejecuciones.size() - 1);
        BigDecimal base = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (ComisionComisionista e : ejecuciones) {
            base = base.add(e.base());
            total = total.add(e.total());
        }
        return new OrdenComision(ultima.ordenId(), ultima.ticker(), ultima.tipoMovimiento(), ultima.ocurridoEn(),
            ejecuciones.size(), base.setScale(2), ultima.porcentaje(), total.setScale(2), suma(ejecuciones));
    }

    /** Pago que el administrador registra. {@code totalEsperado} es opcional. */
    public record Registro(UUID comisionistaId, LocalDate hasta, LocalDate fechaPago, String referencia,
            String notas, BigDecimal totalEsperado) {
    }

    /** Cierre del periodo: lo pendiente de todos los comisionistas hasta un día. */
    public record CierrePeriodo(LocalDate hasta, BigDecimal total, int comisiones,
            List<PendienteComisionista> comisionistas) {
    }

    public record PendienteComisionista(UUID comisionistaId, BigDecimal total, int comisiones,
            Instant primeraComision, Instant ultimaComision, List<ClienteComision> clientes) {
    }

    public record ClienteComision(UUID clienteId, BigDecimal total, int comisiones, List<OrdenComision> ordenes) {
    }

    /** {@code parteComisionista} es lo que se le paga; {@code comision} la comisión total cobrada. */
    public record OrdenComision(UUID ordenId, String ticker, String tipoMovimiento, Instant ultimaEjecucion,
            int ejecuciones, BigDecimal base, BigDecimal porcentaje, BigDecimal comision,
            BigDecimal parteComisionista) {
    }

    /** Lo pendiente de un solo comisionista; sin comisiones, total 0 y fechas nulas. */
    public record PendientePropio(LocalDate hasta, BigDecimal total, int comisiones, Instant primeraComision,
            Instant ultimaComision, List<ClienteComision> clientes) {
    }

    public record DetalleLiquidacion(Liquidacion liquidacion, List<ClienteComision> clientes) {
    }
}
