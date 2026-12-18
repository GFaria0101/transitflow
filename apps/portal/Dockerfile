# syntax=docker/dockerfile:1
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VERSION=dev
ENV VITE_APP_VERSION=${VERSION}
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.29-alpine
ARG VERSION=dev
LABEL org.opencontainers.image.title="transitflow-portal" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.source="https://github.com/GFaria0101/transitflow"
# Aplica correções de segurança publicadas depois da imagem base
USER root
RUN apk upgrade --no-cache
USER nginx
# Valores do docker compose; outro ambiente sobrescreve na subida do contêiner
ENV API_UPSTREAM=http://api:8080 \
    AUTH_AUTHORITY=http://localhost:8180/realms/transitflow \
    AUTH_CLIENT_ID=transitflow-portal \
    PAYMENT_CHECKOUT_URL=http://localhost:8090/checkout
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=5s --timeout=3s --retries=10 CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1
