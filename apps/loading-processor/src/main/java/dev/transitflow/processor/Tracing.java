package dev.transitflow.processor;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;

/** Fachada sobre a API do OpenTelemetry; sem o agente Java (testes), tudo vira no-op. */
final class Tracing {

    static final String PURCHASE_ID = "transitflow.purchase_id";
    static final String LOADING_ID = "transitflow.loading_id";

    private Tracing() {
    }

    static Tracer tracer() {
        return GlobalOpenTelemetry.getTracer("dev.transitflow.loading-processor");
    }

    static void tag(String key, Object value) {
        if (value != null) {
            Span.current().setAttribute(key, value.toString());
        }
    }
}
