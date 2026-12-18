/**
 * Endereços do portal. Em produção vêm de /config.js, gerado pelo nginx a partir das variáveis do
 * contêiner: a mesma imagem serve qualquer ambiente. No `npm run dev` valem as variáveis VITE_* e,
 * na falta delas, os endereços do docker compose.
 */
export type PortalConfig = {
  authority: string;
  clientId: string;
  paymentCheckoutUrl: string;
  version: string;
};

declare global {
  interface Window {
    transitflowConfig?: Partial<PortalConfig>;
  }
}

const defaults: PortalConfig = {
  authority: import.meta.env.VITE_AUTH_AUTHORITY ?? "http://localhost:8180/realms/transitflow",
  clientId: import.meta.env.VITE_AUTH_CLIENT_ID ?? "transitflow-portal",
  paymentCheckoutUrl: import.meta.env.VITE_PAYMENT_CHECKOUT_URL ?? "http://localhost:8090/checkout",
  version: import.meta.env.VITE_APP_VERSION ?? "dev",
};

/** Valores vazios no arquivo do ambiente não apagam o padrão. */
export function resolveConfig(runtime: Partial<PortalConfig> | undefined, fallback: PortalConfig): PortalConfig {
  const present = Object.entries(runtime ?? {}).filter(([, value]) => typeof value === "string" && value !== "");
  return { ...fallback, ...Object.fromEntries(present) };
}

export const config = resolveConfig(typeof window === "undefined" ? undefined : window.transitflowConfig, defaults);
