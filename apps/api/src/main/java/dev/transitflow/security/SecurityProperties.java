package dev.transitflow.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param issuer    valor exato esperado no {@code iss} do token
 * @param jwkSetUri onde buscar as chaves públicas do emissor (pode ser um endereço interno)
 * @param audience  valor que precisa estar no {@code aud}
 */
@ConfigurationProperties("transitflow.security")
public record SecurityProperties(String issuer, String jwkSetUri, String audience) {
}
