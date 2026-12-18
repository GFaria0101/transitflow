# syntax=docker/dockerfile:1
FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /src
COPY pom.xml .
# Camada só com as dependências: muda apenas quando o pom muda, e o cache do CI evita baixá-las de novo
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:25-jre-alpine
ARG VERSION=dev
LABEL org.opencontainers.image.title="transitflow-loading-processor" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.source="https://github.com/GFaria0101/transitflow"
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
# Agente do OpenTelemetry: traces e logs via OTLP. Exportadores desligados por padrão; o Compose liga.
ARG OTEL_AGENT_VERSION=2.34.0
ADD --chmod=644 --checksum=sha256:da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d \
    https://repo1.maven.org/maven2/io/opentelemetry/javaagent/opentelemetry-javaagent/${OTEL_AGENT_VERSION}/opentelemetry-javaagent-${OTEL_AGENT_VERSION}.jar \
    /app/opentelemetry-javaagent.jar
COPY --from=build /src/target/transitflow-loading-processor-*.jar app.jar
# Métricas saem pelo /actuator/prometheus; o polling agendado não gera traces
ENV APP_VERSION=${VERSION} \
    OTEL_SERVICE_NAME=transitflow-loading-processor \
    OTEL_RESOURCE_ATTRIBUTES=service.version=${VERSION} \
    OTEL_TRACES_EXPORTER=none \
    OTEL_LOGS_EXPORTER=none \
    OTEL_METRICS_EXPORTER=none \
    OTEL_INSTRUMENTATION_SPRING_SCHEDULING_ENABLED=false \
    OTEL_INSTRUMENTATION_MICROMETER_ENABLED=false \
    OTEL_INSTRUMENTATION_LOGBACK_APPENDER_EXPERIMENTAL_CAPTURE_KEY_VALUE_PAIR_ATTRIBUTES=true
USER app
EXPOSE 8081
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8081/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-javaagent:/app/opentelemetry-javaagent.jar", "-jar", "app.jar"]
