package dev.transitflow.support;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Emite tokens no formato do Keycloak (realm_access.roles, preferred_username, aud) assinados por
 * uma chave gerada para os testes. A API valida com as mesmas regras de produção.
 */
public final class TestTokens {

    public static final String ISSUER = "http://keycloak.test/realms/transitflow";
    public static final String AUDIENCE = "transitflow-api";

    private static final RSAKey KEY = generate();
    private static final RSAKey OTHER_KEY = generate();

    private TestTokens() {
    }

    public static RSAPublicKey publicKey() {
        try {
            return KEY.toRSAPublicKey();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String issue(String subject, String username, List<String> roles) {
        return sign(KEY, claims(subject, username, roles, ISSUER, AUDIENCE, Instant.now().plus(Duration.ofMinutes(5))));
    }

    public static String withAudience(String audience) {
        return sign(KEY, claims(UUID.randomUUID().toString(), "x", List.of("passenger"), ISSUER, audience,
                Instant.now().plus(Duration.ofMinutes(5))));
    }

    public static String withIssuer(String issuer) {
        return sign(KEY, claims(UUID.randomUUID().toString(), "x", List.of("passenger"), issuer, AUDIENCE,
                Instant.now().plus(Duration.ofMinutes(5))));
    }

    public static String expired() {
        return sign(KEY, claims(UUID.randomUUID().toString(), "x", List.of("passenger"), ISSUER, AUDIENCE,
                Instant.now().minus(Duration.ofMinutes(10))));
    }

    public static String signedByAnotherKey() {
        return sign(OTHER_KEY, claims(UUID.randomUUID().toString(), "x", List.of("passenger"), ISSUER, AUDIENCE,
                Instant.now().plus(Duration.ofMinutes(5))));
    }

    private static JWTClaimsSet claims(String subject, String username, List<String> roles, String issuer,
                                       String audience, Instant expiresAt) {
        return new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(issuer)
                .audience(audience)
                .issueTime(Date.from(expiresAt.minus(Duration.ofMinutes(5))))
                .expirationTime(Date.from(expiresAt))
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generate() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
