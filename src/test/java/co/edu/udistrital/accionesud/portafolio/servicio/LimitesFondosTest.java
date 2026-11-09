package co.edu.udistrital.accionesud.portafolio.servicio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class LimitesFondosTest {

    private final LimitesFondos limites = new LimitesFondos(new BigDecimal("50000"), 1, ZoneId.of("America/New_York"));

    @Test
    void unDiaEntreSemanaEsSuPropiaVentana() {
        // Martes 10-nov-2026, 15:00 en Nueva York.
        LimitesFondos.Ventana v = limites.ventana(Instant.parse("2026-11-10T20:00:00Z"));
        assertThat(v.habil()).isEqualTo(LocalDate.of(2026, 11, 10));
        assertThat(v.desde()).isEqualTo(Instant.parse("2026-11-10T05:00:00Z"));
        assertThat(v.hasta()).isEqualTo(Instant.parse("2026-11-11T05:00:00Z"));
    }

    @Test
    void elFinDeSemanaCuentaComoElLunesYElLunesLoIncluye() {
        // Domingo 8-nov-2026 22:35 en Nueva York (el caso real: 9-nov 03:35 UTC).
        LimitesFondos.Ventana domingo = limites.ventana(Instant.parse("2026-11-09T03:35:58Z"));
        LimitesFondos.Ventana lunes = limites.ventana(Instant.parse("2026-11-09T15:00:00Z"));
        assertThat(domingo).isEqualTo(lunes);
        assertThat(lunes.habil()).isEqualTo(LocalDate.of(2026, 11, 9));
        assertThat(lunes.desde()).isEqualTo(Instant.parse("2026-11-07T05:00:00Z"));
        assertThat(LimitesFondos.diaHabil(LocalDate.of(2026, 11, 7))).isEqualTo(LocalDate.of(2026, 11, 9));
    }
}
