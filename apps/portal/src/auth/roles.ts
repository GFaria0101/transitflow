export type Role = "passenger" | "support" | "admin" | "payment-provider";

/**
 * Lê os perfis do realm no access token. Serve só para decidir o que mostrar na tela: quem autoriza
 * de fato é a API, que valida o token.
 */
export function rolesFromAccessToken(token: string | undefined): Role[] {
  const payload = token?.split(".")[1];
  if (!payload) {
    return [];
  }
  try {
    const json = atob(payload.replace(/-/g, "+").replace(/_/g, "/"));
    const claims = JSON.parse(new TextDecoder().decode(Uint8Array.from(json, (c) => c.charCodeAt(0))));
    const roles: unknown = claims?.realm_access?.roles;
    return Array.isArray(roles) ? roles.filter((role): role is Role => typeof role === "string") : [];
  } catch {
    return [];
  }
}
