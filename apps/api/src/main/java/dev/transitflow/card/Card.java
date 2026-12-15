package dev.transitflow.card;

import java.time.Instant;
import java.util.UUID;

public record Card(UUID id, String number, UUID ownerId, CardStatus status, Instant createdAt) {
}
