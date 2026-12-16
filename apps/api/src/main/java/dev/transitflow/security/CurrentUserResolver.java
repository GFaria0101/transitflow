package dev.transitflow.security;

import java.time.Clock;
import java.util.UUID;

import dev.transitflow.user.UserRepository;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Resolve o parâmetro {@link CurrentUser} dos controllers a partir do token. O usuário é criado em
 * {@code app_user} no primeiro acesso, com o {@code sub} do Keycloak como {@code external_id}.
 */
@Component
class CurrentUserResolver implements HandlerMethodArgumentResolver {

    private final UserRepository users;
    private final Clock clock;

    CurrentUserResolver(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType().equals(CurrentUser.class);
    }

    @Override
    public CurrentUser resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                       NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            throw new IllegalStateException("Requisição sem token JWT");
        }
        String subject = token.getToken().getSubject();
        String username = token.getToken().getClaimAsString("preferred_username");
        if (username == null) {
            username = subject;
        }
        UUID id = users.findOrCreate(subject, username, clock.instant());
        boolean support = token.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + Roles.SUPPORT));
        return new CurrentUser(id, username, support);
    }
}
