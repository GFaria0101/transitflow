package dev.transitflow.user;

import java.util.UUID;

import dev.transitflow.security.CurrentUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController {

    @GetMapping("/api/v1/me")
    Me me(CurrentUser user) {
        return new Me(user.id(), user.username());
    }

    record Me(UUID id, String username) {
    }
}
