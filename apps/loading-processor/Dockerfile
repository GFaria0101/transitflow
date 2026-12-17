# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-25 AS build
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
COPY --from=build /src/target/transitflow-loading-processor-*.jar app.jar
ENV APP_VERSION=${VERSION}
USER app
EXPOSE 8081
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8081/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
