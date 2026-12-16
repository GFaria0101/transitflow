package dev.transitflow.security;

import java.util.UUID;

/**
 * Usuário autenticado na requisição.
 *
 * @param id       identificador interno ({@code app_user.id}), criado no primeiro acesso
 * @param username {@code preferred_username} do token, usado como ator na auditoria
 */
public record CurrentUser(UUID id, String username, boolean support) {

    /** Suporte vê tudo; passageiro só o que é dele. */
    public boolean canSee(UUID ownerId) {
        return support || id.equals(ownerId);
    }
}
