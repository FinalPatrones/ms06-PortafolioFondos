package co.edu.udistrital.accionesud.portafolio.servicio;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Límites que el custodio impone a depósitos y retiros (prefijo {@code ms06.fondos}). En el
 * sandbox de la Broker API de Alpaca: USD 50.000 por día y una transferencia ACH por día
 * hábil en cada sentido. Si ms06 aceptara más, acreditaría un saldo que Alpaca rechaza.
 *
 * @param limiteDiario       monto máximo por día hábil y sentido; 0 = sin límite
 * @param operacionesPorDia  depósitos (o retiros) por día hábil; 0 = sin límite
 * @param zona               zona del mercado en la que se cuentan los días
 */
@ConfigurationProperties("ms06.fondos")
public record LimitesFondos(@DefaultValue("50000") BigDecimal limiteDiario,
        @DefaultValue("1") int operacionesPorDia, @DefaultValue("America/New_York") ZoneId zona) {

    /** Instantes [desde, hasta) del día hábil al que pertenece {@code ahora}. */
    public Ventana ventana(Instant ahora) {
        LocalDate habil = diaHabil(ahora.atZone(zona).toLocalDate());
        // El lunes también reúne lo hecho el sábado y el domingo.
        LocalDate desde = DayOfWeek.MONDAY.equals(habil.getDayOfWeek()) ? habil.minusDays(2) : habil;
        return new Ventana(inicio(desde), inicio(habil.plusDays(1)), habil);
    }

    private Instant inicio(LocalDate fecha) {
        return ZonedDateTime.of(fecha.atStartOfDay(), zona).toInstant();
    }

    /** Sábado y domingo cuentan como el lunes siguiente. */
    static LocalDate diaHabil(LocalDate fecha) {
        return switch (fecha.getDayOfWeek()) {
            case SATURDAY -> fecha.plusDays(2);
            case SUNDAY -> fecha.plusDays(1);
            default -> fecha;
        };
    }

    /** Ventana de un día hábil; {@code habil} es la fecha que se muestra al usuario. */
    public record Ventana(Instant desde, Instant hasta, LocalDate habil) {
    }
}
