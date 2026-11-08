package co.edu.udistrital.accionesud.portafolio.libro;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Conexión de solo lectura a db02 (prefijo {@code ms06.db02}). En la VPS llegan
 * {@code DB02_*} en {@code ms06.datos.env} (rol bases_datos de inf05). Sin URL, las
 * lecturas pesadas van al primario db01.
 *
 * @param url JDBC de db02; vacía para leer del primario
 * @param usuario usuario de PostgreSQL
 * @param clave clave de PostgreSQL
 * @param pool conexiones máximas del pool de db02
 */
@ConfigurationProperties("ms06.db02")
public record PropiedadesDb02(String url, String usuario, String clave, int pool) {

    /** Hay una db02 configurada (distinta de "leer del primario"). */
    public boolean configurada() {
        return url != null && !url.isBlank();
    }
}
