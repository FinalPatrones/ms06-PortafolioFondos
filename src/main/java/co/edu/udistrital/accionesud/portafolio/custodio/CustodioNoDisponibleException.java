package co.edu.udistrital.accionesud.portafolio.custodio;

/** ms05 no respondió: no se sabe qué depósitos están liquidados (503 CUSTODIO_NO_DISPONIBLE). */
public class CustodioNoDisponibleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CustodioNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
