package co.edu.udistrital.accionesud.portafolio.otp;

/**
 * A dónde se envió el código y cuántos segundos dura. El destino llega enmascarado
 * desde ms01 ({@code an***@ejemplo.com} o {@code +57******4567}).
 */
public record DesafioOtp(String canal, String destino, long expiraEn) {
}
