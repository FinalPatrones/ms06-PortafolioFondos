package co.edu.udistrital.accionesud.portafolio.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResolutorUsuarioTest {

    private static final String ID = "11111111-2222-3333-4444-555555555555";

    @Test
    void leeLasCabecerasDeInf01() {
        UsuarioAutenticado usuario = ResolutorUsuario.desde(" " + ID + " ", "INVERSIONISTA, COMISIONISTA,", "ACTIVO");

        assertThat(usuario).isEqualTo(
            new UsuarioAutenticado(UUID.fromString(ID), Set.of("INVERSIONISTA", "COMISIONISTA"), "ACTIVO"));
        assertThat(usuario.puedeMoverFondos()).isTrue();
    }

    @Test
    void sinRolesNiEstadoNoMueveFondos() {
        UsuarioAutenticado usuario = ResolutorUsuario.desde(ID, null, null);

        assertThat(usuario.roles()).isEmpty();
        assertThat(usuario.estado()).isEmpty();
        assertThat(usuario.puedeMoverFondos()).isFalse();
    }

    @Test
    void unIdVacioOInvalidoNoEsUnUsuario() {
        assertThatThrownBy(() -> ResolutorUsuario.desde(null, null, null)).isInstanceOf(SinUsuarioException.class);
        assertThatThrownBy(() -> ResolutorUsuario.desde(" ", null, null)).isInstanceOf(SinUsuarioException.class);
        assertThatThrownBy(() -> ResolutorUsuario.desde("123", null, null)).isInstanceOf(SinUsuarioException.class);
    }
}
