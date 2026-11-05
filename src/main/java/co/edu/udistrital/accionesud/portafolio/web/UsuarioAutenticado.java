package co.edu.udistrital.accionesud.portafolio.web;

import java.util.Set;
import java.util.UUID;

/**
 * Usuario de la petición, tal como lo entrega inf01 tras validar el JWT con
 * {@code auth_request} de ms01: {@code X-Usuario-Id}, {@code X-Usuario-Roles} y
 * {@code X-Usuario-Estado}. inf01 borra esas cabeceras si las manda el cliente, así que
 * nunca se toma el usuario del cuerpo ni de la URL.
 */
public record UsuarioAutenticado(UUID id, Set<String> roles, String estado) {

    public static final String CABECERA_ID = "X-Usuario-Id";
    public static final String CABECERA_ROLES = "X-Usuario-Roles";
    public static final String CABECERA_ESTADO = "X-Usuario-Estado";

    /** Un inversionista ACTIVO: los restringidos consultan, pero no mueven dinero (HU-07 CA3). */
    public boolean puedeMoverFondos() {
        return roles.contains("INVERSIONISTA") && "ACTIVO".equals(estado);
    }
}
