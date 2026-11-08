package co.edu.udistrital.accionesud.portafolio.servicio;

import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios;
import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios.Precio;
import co.edu.udistrital.accionesud.portafolio.dominio.CuentaSaldo;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.OperacionRechazadaException;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.libro.LecturasDb02;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Portafolio valorizado (S4-10 · HU-34 · RF-28 · CU-16): posiciones con el último precio
 * de ms03, valor actual, costo, ganancia o pérdida no realizada y su porcentaje. Posiciones
 * y PyG se leen de db02; el saldo, del primario (es lo que el usuario mira tras comprar).
 */
@Service
public class PortafolioServicio {

    private final LecturasDb02 lecturas;
    private final Precios precios;
    private final FondosServicio fondos;

    public PortafolioServicio(LecturasDb02 lecturas, Precios precios, FondosServicio fondos) {
        this.lecturas = lecturas;
        this.precios = precios;
        this.fondos = fondos;
    }

    public Portafolio portafolio(UUID usuarioId) {
        List<Posicion> posiciones = lecturas.posiciones(usuarioId);
        Map<String, Precio> actuales = precios.de(posiciones.stream().map(Posicion::ticker).toList());
        List<Valorizada> valorizadas = posiciones.stream()
            .map(p -> Valorizada.de(p, actuales.get(p.ticker()))).toList();
        BigDecimal costo = valorizadas.stream().map(Valorizada::costo).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal valor = valorizadas.stream().map(v -> v.valorActual() == null ? v.costo() : v.valorActual())
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pyg = valor.subtract(costo);
        CuentaSaldo saldo = fondos.saldo(usuarioId);
        return new Portafolio(valorizadas, Montos.dinero(valor), Montos.dinero(costo), Montos.dinero(pyg),
            pct(pyg, costo), saldo, Montos.dinero(valor.add(saldo.total())));
    }

    public Valorizada posicion(UUID usuarioId, String ticker) {
        String t = ticker.toUpperCase(java.util.Locale.ROOT);
        Posicion p = lecturas.posicion(usuarioId, t).orElseThrow(() ->
            new OperacionRechazadaException(OperacionRechazadaException.NO_ENCONTRADO, "No tiene acciones de " + t));
        return Valorizada.de(p, precios.de(List.of(t)).get(t));
    }

    /** Realizada en el periodo y no realizada de las posiciones abiertas. */
    public Pyg pyg(UUID usuarioId, Instant desde, Instant hasta) {
        return new Pyg(desde, hasta, Montos.dinero(lecturas.pygRealizada(usuarioId, desde, hasta)),
            portafolio(usuarioId).pygNoRealizada());
    }

    static BigDecimal pct(BigDecimal parte, BigDecimal base) {
        return base.signum() == 0 ? BigDecimal.ZERO.setScale(2)
            : parte.multiply(Montos.CIEN).divide(base, 2, RoundingMode.HALF_UP);
    }

    /** Posición con su valor de mercado; los campos de precio son nulos si ms03 no lo tiene. */
    public record Valorizada(String ticker, String mercadoCodigo, BigDecimal cantidad, BigDecimal cantidadReservada,
            BigDecimal costoPromedio, BigDecimal costo, BigDecimal precioActual, BigDecimal valorActual,
            BigDecimal pyg, BigDecimal pygPct, boolean precioDesactualizado) {

        static Valorizada de(Posicion p, Precio precio) {
            BigDecimal costo = Montos.dinero(p.cantidad().multiply(p.costoPromedio()));
            if (precio == null) {
                return new Valorizada(p.ticker(), p.mercadoCodigo(), p.cantidad().stripTrailingZeros(),
                    p.cantidadReservada().stripTrailingZeros(), p.costoPromedio(), costo, null, null, null, null,
                    true);
            }
            BigDecimal valor = Montos.dinero(p.cantidad().multiply(precio.valor()));
            BigDecimal pyg = valor.subtract(costo);
            return new Valorizada(p.ticker(), p.mercadoCodigo(), p.cantidad().stripTrailingZeros(),
                p.cantidadReservada().stripTrailingZeros(), p.costoPromedio(), costo, Montos.precio(precio.valor()),
                valor, pyg, pct(pyg, costo), precio.desactualizado());
        }
    }

    /** Portafolio completo con totales y el saldo, para la pantalla de CU-16. */
    public record Portafolio(List<Valorizada> posiciones, BigDecimal valorActual, BigDecimal costo,
            BigDecimal pygNoRealizada, BigDecimal pygPct, CuentaSaldo saldo, BigDecimal patrimonio) {
    }

    /** Ganancias y pérdidas de un periodo. */
    public record Pyg(Instant desde, Instant hasta, BigDecimal realizada, BigDecimal noRealizada) {
    }
}
