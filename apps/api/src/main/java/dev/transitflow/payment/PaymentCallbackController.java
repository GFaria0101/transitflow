package dev.transitflow.payment;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint chamado pelo simulador de pagamentos. */
@RestController
class PaymentCallbackController {

    private final PaymentCallbackService service;

    PaymentCallbackController(PaymentCallbackService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/payment-provider/callbacks")
    PaymentCallbackService.CallbackResult callback(@Valid @RequestBody PaymentCallback callback) {
        return service.handle(callback.eventId(), callback.providerReference(), callback.result());
    }

    record PaymentCallback(@NotNull UUID eventId, @NotBlank String providerReference,
                           @NotNull PaymentStatus result) {
    }
}
