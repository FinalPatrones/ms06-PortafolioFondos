package co.edu.udistrital.accionesud.portafolio.web;

import co.edu.udistrital.accionesud.portafolio.otp.OperacionFondos;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * Cuerpo de {@code POST /fondos/otp}. El monto debe ser el mismo que después se envía
 * al depósito o al retiro: el código queda atado a él.
 */
@Schema(example = "{\"operacion\":\"RETIRO\",\"monto\":150.00}")
public record SolicitudOtpFondosDto(
        @NotNull OperacionFondos operacion,
        @NotNull @DecimalMin(value = "0.01", message = "debe ser mayor que cero")
        @Digits(integer = 9, fraction = 2, message = "máximo 9 enteros y 2 decimales") BigDecimal monto) {
}
