package dev.transitflow.loading;

import java.util.List;
import java.util.UUID;

import dev.transitflow.audit.AuditEntry;
import dev.transitflow.audit.AuditRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Funções do operador de suporte. Até a fase 6, o ator vem do cabeçalho {@code X-Actor};
 * depois passa a vir do token, com o perfil de suporte exigido.
 */
@RestController
@RequestMapping("/api/v1/support")
@Validated
class SupportController {

    private final LoadingRepository loadings;
    private final LoadingService service;
    private final AuditRepository audit;

    SupportController(LoadingRepository loadings, LoadingService service, AuditRepository audit) {
        this.loadings = loadings;
        this.service = service;
        this.audit = audit;
    }

    @GetMapping("/loadings")
    List<Loading> list(@RequestParam(defaultValue = "FAILED") LoadingStatus status,
                       @RequestParam(defaultValue = "50") int limit) {
        return loadings.findByStatus(status, Math.clamp(limit, 1, 200));
    }

    @PostMapping("/loadings/{loadingId}/reprocess")
    Loading reprocess(@PathVariable UUID loadingId,
                      @RequestHeader("X-Actor") @NotBlank @Size(max = 100) String actor,
                      @Valid @RequestBody ReprocessRequest request) {
        return service.reprocess(loadingId, actor, request.reason());
    }

    @GetMapping("/audit")
    List<AuditEntry> audit(@RequestParam UUID referenceId) {
        return audit.findByReference(referenceId);
    }

    record ReprocessRequest(@NotBlank @Size(max = 500) String reason) {
    }
}
