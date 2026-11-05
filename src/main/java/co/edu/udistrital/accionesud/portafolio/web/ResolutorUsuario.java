package co.edu.udistrital.accionesud.portafolio.web;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Llena los parámetros {@link UsuarioAutenticado} de los controladores con las cabeceras de inf01. */
@Configuration
public class ResolutorUsuario implements HandlerMethodArgumentResolver, WebMvcConfigurer {

    @Override
    public boolean supportsParameter(MethodParameter parametro) {
        return UsuarioAutenticado.class.equals(parametro.getParameterType());
    }

    @Override
    public UsuarioAutenticado resolveArgument(MethodParameter parametro, ModelAndViewContainer modelo,
            NativeWebRequest peticion, WebDataBinderFactory fabrica) {
        return desde(peticion.getHeader(UsuarioAutenticado.CABECERA_ID),
            peticion.getHeader(UsuarioAutenticado.CABECERA_ROLES),
            peticion.getHeader(UsuarioAutenticado.CABECERA_ESTADO));
    }

    static UsuarioAutenticado desde(String id, String roles, String estado) {
        if (id == null || id.isBlank()) {
            throw new SinUsuarioException();
        }
        UUID usuarioId;
        try {
            usuarioId = UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            throw new SinUsuarioException(e);
        }
        Set<String> conjunto = roles == null ? Set.of() : Arrays.stream(roles.split(","))
            .map(String::trim).filter(r -> !r.isEmpty()).collect(Collectors.toUnmodifiableSet());
        return new UsuarioAutenticado(usuarioId, conjunto, estado == null ? "" : estado.trim());
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolutores) {
        resolutores.add(this);
    }
}
