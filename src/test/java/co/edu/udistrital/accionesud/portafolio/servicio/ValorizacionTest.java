package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;

import co.edu.udistrital.accionesud.portafolio.cotizaciones.Precios.Precio;
import co.edu.udistrital.accionesud.portafolio.dominio.Montos;
import co.edu.udistrital.accionesud.portafolio.dominio.Posicion;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.EstadoReserva;
import co.edu.udistrital.accionesud.portafolio.dominio.Reserva.TipoReserva;
import co.edu.udistrital.accionesud.portafolio.servicio.PortafolioServicio.Valorizada;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** AUD-223 · Valorización y ganancias o pérdidas del portafolio, sin base de datos. */
class ValorizacionTest {

    private static final Instant AHORA = Instant.parse("2026-11-05T15:00:00Z");
    private static final UUID USUARIO = UUID.randomUUID();
    private static final BigDecimal DOS_POR_CIENTO = BigDecimal.valueOf(2);

    private static Posicion posicion(String cantidad, String costo) {
        return new Posicion(USUARIO, "AAPL", "NASDAQ", new BigDecimal(cantidad), BigDecimal.ZERO,
            new BigDecimal(costo), AHORA);
    }

    @Test
    void elCostoPromedioEsPonderadoPorCantidad() {
        Posicion p = Posicion.nueva(USUARIO, "AAPL", "NASDAQ", AHORA)
            .comprar(new BigDecimal("4"), new BigDecimal("228.41"), AHORA)
            .comprar(new BigDecimal("6"), new BigDecimal("228.50"), AHORA);
        assertThat(p.cantidad()).isEqualByComparingTo("10");
        assertThat(p.costoPromedio()).isEqualByComparingTo("228.4640");
    }

    @Test
    void venderNoCambiaElCostoPromedioYLiberaLoReservado() {
        Posicion p = posicion("10", "100").reservar(new BigDecimal("4"), AHORA).vender(new BigDecimal("4"), AHORA);
        assertThat(p.cantidad()).isEqualByComparingTo("6");
        assertThat(p.cantidadReservada()).isEqualByComparingTo("0");
        assertThat(p.costoPromedio()).isEqualByComparingTo("100");
        assertThat(p.reservar(new BigDecimal("-50"), AHORA).cantidadReservada()).isEqualByComparingTo("0");
    }

    @Test
    void gananciaYPerdidaNoRealizadas() {
        Valorizada sube = Valorizada.de(posicion("10", "200"), new Precio(new BigDecimal("220"), false));
        assertThat(sube.valorActual()).isEqualByComparingTo("2200.00");
        assertThat(sube.pyg()).isEqualByComparingTo("200.00");
        assertThat(sube.pygPct()).isEqualByComparingTo("10.00");

        Valorizada baja = Valorizada.de(posicion("3", "150"), new Precio(new BigDecimal("120.555"), true));
        assertThat(baja.valorActual()).isEqualByComparingTo("361.67");
        assertThat(baja.pyg()).isEqualByComparingTo("-88.33");
        assertThat(baja.pygPct()).isEqualByComparingTo("-19.63");
        assertThat(baja.precioDesactualizado()).isTrue();

        Valorizada sinPrecio = Valorizada.de(posicion("2", "50"), null);
        assertThat(sinPrecio.precioActual()).isNull();
        assertThat(sinPrecio.costo()).isEqualByComparingTo("100.00");
    }

    @Test
    void redondeoDeLaComisionEsHalfUp() {
        assertThat(Montos.porcentaje(new BigDecimal("0.25"), DOS_POR_CIENTO)).isEqualByComparingTo("0.01");
        assertThat(Montos.porcentaje(new BigDecimal("913.64"), DOS_POR_CIENTO)).isEqualByComparingTo("18.27");
        assertThat(Montos.porcentaje(new BigDecimal("1371.00"), DOS_POR_CIENTO)).isEqualByComparingTo("27.42");
    }

    @Test
    void laReservaQuedaConsumidaSiSeEjecutoAlgoYLiberadaSiNo() {
        Reserva r = new Reserva(UUID.randomUUID(), UUID.randomUUID(), USUARIO, TipoReserva.FONDOS,
            new BigDecimal("100"), null, null, new BigDecimal("100"), EstadoReserva.ACTIVA, AHORA, null);
        assertThat(r.cerrar(AHORA).estado()).isEqualTo(EstadoReserva.LIBERADA);
        assertThat(r.consumir(new BigDecimal("30")).cerrar(AHORA).estado()).isEqualTo(EstadoReserva.CONSUMIDA);
        assertThat(r.consumir(new BigDecimal("500")).pendiente()).isEqualByComparingTo("0");
    }
}
