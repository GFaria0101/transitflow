import { ApiError, createApi } from "./client";

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", ...headers } });

describe("createApi", () => {
  it("envia o token e a Idempotency-Key e identifica a repetição", async () => {
    const fetchMock = vi.fn().mockResolvedValue(json(200, { id: "p1" }, { "Idempotent-Replayed": "true" }));
    const api = createApi(() => "abc", fetchMock);

    const result = await api.createPurchase("chave-1", "c1", "SINGLE_TRIP");

    expect(result).toEqual({ purchase: { id: "p1" }, replayed: true });
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(url).toBe("/api/v1/purchases");
    expect(init.headers).toMatchObject({ Authorization: "Bearer abc", "Idempotency-Key": "chave-1" });
    expect(JSON.parse(init.body)).toEqual({ cardId: "c1", productCode: "SINGLE_TRIP" });
  });

  it("converte Problem Details em ApiError", async () => {
    const api = createApi(
      () => "abc",
      vi.fn().mockResolvedValue(json(422, { code: "CARD_NOT_ACTIVE", detail: "Cartão bloqueado" })),
    );
    await expect(api.purchase("x")).rejects.toMatchObject({ status: 422, code: "CARD_NOT_ACTIVE", message: "Cartão bloqueado" });
  });

  it("marca falha de rede", async () => {
    const api = createApi(() => undefined, vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    const error = await api.products().catch((e: ApiError) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).network).toBe(true);
  });
});
