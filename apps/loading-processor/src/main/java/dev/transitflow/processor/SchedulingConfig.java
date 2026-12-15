package dev.transitflow.processor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Liga o agendador de novas tentativas. Pode ser desligado com {@code transitflow.workers.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "transitflow.workers.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
}
