package co.edu.udistrital.accionesud.portafolio.eventos;

import java.math.BigDecimal;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Evento leído de {@code ms06.eventos}: sobre plano y acceso a sus campos (contratos §1.2 y §1.3). */
public record EventoRecibido(UUID eventId, String tipo, JsonNode cuerpo) {

    public static EventoRecibido de(JsonNode cuerpo) {
        if (cuerpo == null || !cuerpo.isObject()) {
            throw new EventoInvalidoException("el cuerpo no es un objeto JSON");
        }
        return new EventoRecibido(uuid(cuerpo, "eventId"), texto(cuerpo, "tipo"), cuerpo);
    }

    public String texto(String campo) {
        return texto(cuerpo, campo);
    }

    public String textoOpcional(String campo) {
        JsonNode valor = cuerpo.path(campo);
        return valor.isString() && !valor.stringValue().isBlank() ? valor.stringValue() : null;
    }

    public UUID uuid(String campo) {
        return uuid(cuerpo, campo);
    }

    public UUID uuidOpcional(String campo) {
        String valor = textoOpcional(campo);
        return valor == null ? null : uuid(cuerpo, campo);
    }

    /** Los montos viajan como texto decimal ({@code "228.41"}); se acepta también un número JSON. */
    public BigDecimal decimal(String campo) {
        JsonNode valor = cuerpo.path(campo);
        try {
            if (valor.isNumber()) {
                return valor.decimalValue();
            }
            if (valor.isString()) {
                return new BigDecimal(valor.stringValue().trim());
            }
        } catch (NumberFormatException e) {
            throw new EventoInvalidoException(campo + " no es un decimal", e);
        }
        throw new EventoInvalidoException("falta el campo decimal " + campo);
    }

    private static String texto(JsonNode cuerpo, String campo) {
        JsonNode valor = cuerpo.path(campo);
        if (!valor.isString() || valor.stringValue().isBlank()) {
            throw new EventoInvalidoException("falta el campo " + campo);
        }
        return valor.stringValue();
    }

    private static UUID uuid(JsonNode cuerpo, String campo) {
        try {
            return UUID.fromString(texto(cuerpo, campo));
        } catch (IllegalArgumentException e) {
            throw new EventoInvalidoException(campo + " no es un UUID", e);
        }
    }
}
