package dev.transitflow.shared;

import java.time.Duration;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Indicadores que só o banco conhece, lidos a cada coleta do Prometheus (consultas pequenas, com
 * índice ou sobre poucas linhas). São a base dos alertas de operação.
 */
@Component
class OperationalMetrics {

    /** Carregamento sem estado final depois deste tempo indica processador parado ou fila travada. */
    static final Duration OVERDUE_AFTER = Duration.ofMinutes(2);

    OperationalMetrics(JdbcClient jdbc, MeterRegistry meters) {
        Gauge.builder("transitflow.outbox.pending", () -> number(jdbc,
                        "select count(*) from outbox_event where published_at is null"))
                .description("Eventos gravados e ainda não publicados no broker")
                .register(meters);
        Gauge.builder("transitflow.outbox.oldest.pending.age", () -> number(jdbc, """
                        select coalesce(extract(epoch from now() - min(created_at)), 0)
                        from outbox_event where published_at is null"""))
                .description("Idade do evento pendente mais antigo")
                .baseUnit("seconds")
                .register(meters);
        Gauge.builder("transitflow.loadings.overdue", () -> number(jdbc, """
                        select count(*) from loading
                        where status in ('PENDING', 'RETRY_SCHEDULED')
                          and created_at < now() - make_interval(secs => %d)""".formatted(OVERDUE_AFTER.toSeconds())))
                .description("Compras pagas sem carregamento concluído há mais de " + OVERDUE_AFTER.toMinutes() + " minutos")
                .register(meters);
        Gauge.builder("transitflow.loadings.failed", () -> number(jdbc,
                        "select count(*) from loading where status = 'FAILED'"))
                .description("Carregamentos aguardando o suporte")
                .register(meters);
    }

    private static double number(JdbcClient jdbc, String sql) {
        try {
            return jdbc.sql(sql).query(Number.class).single().doubleValue();
        } catch (RuntimeException e) {
            return Double.NaN; // banco indisponível: o Prometheus registra ausência de valor
        }
    }
}
