import type { AuditEntry, Card, CardDetails, Loading, LoadingStatus, Me, Product, Purchase } from "./types";

/** Erro da API (Problem Details) ou de rede ({@code status} 0). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | undefined,
    message: string,
  ) {
    super(message);
  }

  get network(): boolean {
    return this.status === 0;
  }
}

export interface CreatePurchaseResult {
  purchase: Purchase;
  replayed: boolean;
}

export type TokenSource = () => string | undefined;

export function createApi(token: TokenSource, fetchImpl: typeof fetch = (...args) => fetch(...args)) {
  async function request<T>(method: string, path: string, body?: unknown, headers: Record<string, string> = {}) {
    const bearer = token();
    let response: Response;
    try {
      response = await fetchImpl(`/api/v1${path}`, {
        method,
        headers: {
          Accept: "application/json",
          ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
          ...(bearer ? { Authorization: `Bearer ${bearer}` } : {}),
          ...headers,
        },
        body: body !== undefined ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new ApiError(0, "NETWORK", "Não foi possível falar com o servidor.");
    }
    if (!response.ok) {
      const problem = await response.json().catch(() => ({}) as Record<string, unknown>);
      throw new ApiError(
        response.status,
        typeof problem.code === "string" ? problem.code : undefined,
        typeof problem.detail === "string" ? problem.detail : defaultMessage(response.status),
      );
    }
    return { body: (await response.json()) as T, headers: response.headers };
  }

  const get = async <T>(path: string) => (await request<T>("GET", path)).body;

  return {
    me: () => get<Me>("/me"),
    myCards: () => get<Card[]>("/me/cards"),
    issueCard: async () => (await request<Card>("POST", "/me/cards")).body,
    card: (id: string) => get<CardDetails>(`/cards/${encodeURIComponent(id)}`),
    cardPurchases: (id: string) => get<Purchase[]>(`/cards/${encodeURIComponent(id)}/purchases`),
    products: () => get<Product[]>("/products"),
    purchase: (id: string) => get<Purchase>(`/purchases/${encodeURIComponent(id)}`),
    createPurchase: async (idempotencyKey: string, cardId: string, productCode: string) => {
      const { body, headers } = await request<Purchase>(
        "POST",
        "/purchases",
        { cardId, productCode },
        { "Idempotency-Key": idempotencyKey },
      );
      return { purchase: body, replayed: headers.get("Idempotent-Replayed") === "true" } as CreatePurchaseResult;
    },
    loadings: (status: LoadingStatus = "FAILED") => get<Loading[]>(`/support/loadings?status=${status}&limit=100`),
    reprocess: async (loadingId: string, reason: string) =>
      (await request<Loading>("POST", `/support/loadings/${encodeURIComponent(loadingId)}/reprocess`, { reason })).body,
    audit: (referenceId: string) => get<AuditEntry[]>(`/support/audit?referenceId=${encodeURIComponent(referenceId)}`),
  };
}

export type Api = ReturnType<typeof createApi>;

function defaultMessage(status: number): string {
  switch (status) {
    case 401:
      return "Sua sessão expirou. Entre novamente.";
    case 403:
      return "Seu perfil não tem acesso a esta operação.";
    case 404:
      return "Não encontrado.";
    default:
      return `Erro inesperado (HTTP ${status}).`;
  }
}
