package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.dominio.ComisionCobrada;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable;
import co.edu.udistrital.accionesud.portafolio.libro.LibroContable.ParametroComision;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Comisión de Acciones UD (S4-03 · HU-36 · RF-08 · RF-09): porcentaje por mercado (2 % por
 * defecto) sobre precio × cantidad, redondeado a 2 decimales. Con comisionista se divide
 * 60 % Acciones UD / 40 % comisionista; sin él, todo es de la plataforma. Los parámetros
 * tienen vigencia: cambiarlos no altera las comisiones ya cobradas.
 */
@Service
public class ComisionesServicio {

    /** Órdenes por consulta en {@link #deOrdenes}. */
    static final int MAXIMO_ORDENES = 200;

    private final LibroContable libro;
    private final Clock reloj;

    public ComisionesServicio(LibroContable libro, Clock reloj) {
        this.libro = libro;
        this.reloj = reloj;
    }

    @Transactional(readOnly = true)
    public ComisionCobrada calcular(String mercadoCodigo, BigDecimal base, UUID comisionistaId) {
        return calcular(mercadoCodigo, base, comisionistaId, reloj.instant());
    }

    ComisionCobrada calcular(String mercadoCodigo, BigDecimal base, UUID comisionistaId, Instant ahora) {
        BigDecimal baseDinero = Montos.dinero(base);
        BigDecimal porcentaje = libro.porcentajeComision(mercadoCodigo, ahora);
        BigDecimal total = Montos.porcentaje(baseDinero, porcentaje);
        BigDecimal parteAccionesUd = total;
        if (comisionistaId != null) {
            parteAccionesUd = Montos.porcentaje(total, libro.division(ahora)[0]);
        }
        return new ComisionCobrada(baseDinero, porcentaje, total, parteAccionesUd, total.subtract(parteAccionesUd),
            comisionistaId);
    }

    /** Comisión real de las órdenes pedidas (las que aún no se ejecutan no aparecen). Máximo 200. */
    @Transactional(readOnly = true)
    public List<LibroContable.ComisionOrden> deOrdenes(List<UUID> ordenes) {
        return libro.comisionesDeOrdenes(ordenes.stream().distinct().limit(MAXIMO_ORDENES).toList());
    }

    @Transactional(readOnly = true)
    public Parametros parametros() {
        Instant ahora = reloj.instant();
        BigDecimal[] division = libro.division(ahora);
        return new Parametros(libro.parametrosComision(ahora), division[0], division[1]);
    }

    /** Nuevos parámetros, vigentes desde ahora. */
    @Transactional
    public Parametros actualizar(String mercadoCodigo, BigDecimal porcentaje, BigDecimal pctAccionesUd) {
        Instant ahora = reloj.instant();
        if (porcentaje != null) {
            exigirRango(porcentaje, BigDecimal.TEN, "El porcentaje de comisión debe estar entre 0 y 10");
            libro.nuevoPorcentaje(mercadoCodigo == null ? "*" : mercadoCodigo, porcentaje, ahora);
        }
        if (pctAccionesUd != null) {
            exigirRango(pctAccionesUd, Montos.CIEN, "La parte de Acciones UD debe estar entre 0 y 100");
            libro.nuevaDivision(pctAccionesUd, Montos.CIEN.subtract(pctAccionesUd), ahora);
        }
        return parametros();
    }

    private static void exigirRango(BigDecimal valor, BigDecimal maximo, String mensaje) {
        if (valor.signum() < 0 || valor.compareTo(maximo) > 0) {
            throw new OperacionRechazadaException(OperacionRechazadaException.DATOS_INVALIDOS, mensaje);
        }
    }

    /** Porcentaje vigente por mercado ({@code '*'} = por defecto) y división con comisionista. */
    public record Parametros(List<ParametroComision> comisiones, BigDecimal pctAccionesUd,
            BigDecimal pctComisionista) {
    }
}
