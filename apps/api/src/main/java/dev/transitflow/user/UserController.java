package dev.transitflow.user;

import java.net.URI;
import java.time.Clock;
import java.util.UUID;

import dev.transitflow.shared.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cadastro mínimo enquanto o Keycloak não entra (fase 6). Depois, o usuário passa a ser
 * criado a partir do token, usando o {@code sub} como {@code externalId}.
 */
@RestController
@RequestMapping("/api/v1/users")
class UserController {

    private final UserRepository users;
    private final Clock clock;

    UserController(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
        UUID id = users.insertIfAbsent(request.externalId(), request.displayName(), clock.instant())
                .orElseThrow(() -> ApiException.conflict("USER_EXISTS",
                        "Já existe um usuário com externalId " + request.externalId()));
        return ResponseEntity.created(URI.create("/api/v1/users/" + id))
                .body(new UserResponse(id, request.externalId(), request.displayName()));
    }

    record CreateUserRequest(@NotBlank @Size(max = 100) String externalId,
                             @NotBlank @Size(max = 100) String displayName) {
    }

    record UserResponse(UUID id, String externalId, String displayName) {
    }
}
