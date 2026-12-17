/** Endereços configuráveis no build (variáveis VITE_*); os padrões são os do docker compose. */
export const config = {
  authority: import.meta.env.VITE_AUTH_AUTHORITY ?? "http://localhost:8180/realms/transitflow",
  clientId: import.meta.env.VITE_AUTH_CLIENT_ID ?? "transitflow-portal",
  paymentCheckoutUrl: import.meta.env.VITE_PAYMENT_CHECKOUT_URL ?? "http://localhost:8090/checkout",
  version: import.meta.env.VITE_APP_VERSION ?? "dev",
};
