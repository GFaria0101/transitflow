package dev.transitflow.security;

/** Perfis do realm {@code transitflow} no Keycloak. */
public final class Roles {

    public static final String PASSENGER = "passenger";
    public static final String SUPPORT = "support";
    public static final String ADMIN = "admin";
    public static final String PAYMENT_PROVIDER = "payment-provider";

    private Roles() {
    }
}
