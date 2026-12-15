package dev.transitflow.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Liga os workers em segundo plano (relay da outbox e novas tentativas de carregamento).
 * Pode ser desligado com {@code transitflow.workers.enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "transitflow.workers.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
}
