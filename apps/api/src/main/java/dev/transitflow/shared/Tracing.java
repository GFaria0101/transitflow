package dev.transitflow.shared;

import java.util.HashMap;
import java.util.Map;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;

/**
 * Pequena fachada sobre a API do OpenTelemetry. Em produção o agente Java fornece a implementação;
 * nos testes, sem agente, tudo vira no-op.
 */
public final class Tracing {

    public static final String PURCHASE_ID = "transitflow.purchase_id";
    public static final String LOADING_ID = "transitflow.loading_id";

    private static final TextMapGetter<Map<String, String>> MAP_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
            return carrier.keySet();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
            return carrier == null ? null : carrier.get(key);
        }
    };

    private Tracing() {
    }

    public static Tracer tracer() {
        return GlobalOpenTelemetry.getTracer("dev.transitflow.api");
    }

    /** Marca o span atual, para encontrar o trace pela compra ou pelo carregamento. */
    public static void tag(String key, Object value) {
        if (value != null) {
            Span.current().setAttribute(key, value.toString());
        }
    }

    /** {@code traceparent} do contexto atual, ou {@code null} se não houver trace. */
    public static String currentTraceparent() {
        Map<String, String> carrier = new HashMap<>();
        GlobalOpenTelemetry.getPropagators().getTextMapPropagator().inject(Context.current(), carrier, Map::put);
        return carrier.get("traceparent");
    }

    /** Contexto a partir de um {@code traceparent} gravado; contexto raiz se não houver. */
    public static Context contextFrom(String traceparent) {
        if (traceparent == null) {
            return Context.root();
        }
        return GlobalOpenTelemetry.getPropagators().getTextMapPropagator()
                .extract(Context.root(), Map.of("traceparent", traceparent), MAP_GETTER);
    }
}
