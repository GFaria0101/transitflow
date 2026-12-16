import { screen } from "@testing-library/react";
import { ApiError } from "../api/client";
import { renderRoute } from "../test/render";
import { PurchasePage } from "./PurchasePage";

const base = {
  id: "p1",
  cardId: "c1",
  productCode: "SINGLE_TRIP",
  amount: "1.80",
  currency: "EUR",
  createdAt: "2026-12-16T10:00:00Z",
  updatedAt: "2026-12-16T10:00:00Z",
  payment: { providerReference: "PAY-0123456789ABCDEF0123", status: "CONFIRMED" },
};

describe("PurchasePage", () => {
  it("acompanha a compra até concluir, mostrando a nova tentativa", async () => {
    const purchase = vi
      .fn()
      .mockResolvedValueOnce({
        ...base,
        status: "PAID",
        loading: { id: "l1", status: "RETRY_SCHEDULED", attempts: 1, lastError: "Sistema de cartões indisponível", nextAttemptAt: null, completedAt: null },
      })
      .mockResolvedValue({
        ...base,
        status: "COMPLETED",
        loading: { id: "l1", status: "COMPLETED", attempts: 2, lastError: null, nextAttemptAt: null, completedAt: "2026-12-16T10:00:05Z" },
      });
    renderRoute(<PurchasePage pollMs={10} />, { path: "/purchases/:purchaseId", url: "/purchases/p1", api: { purchase } });

    expect(await screen.findByText(/Nova tentativa agendada · 1 tentativa · Sistema de cartões indisponível/)).toBeInTheDocument();
    expect(await screen.findByText("Concluída")).toBeInTheDocument();
    expect(screen.getByText("Carregado · 2 tentativas")).toBeInTheDocument();
    const calls = purchase.mock.calls.length;
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(purchase.mock.calls.length).toBe(calls);
  });

  it("mostra o link de pagamento enquanto aguarda", async () => {
    renderRoute(<PurchasePage pollMs={10_000} />, {
      path: "/purchases/:purchaseId",
      url: "/purchases/p1",
      api: { purchase: vi.fn().mockResolvedValue({ ...base, status: "PENDING_PAYMENT", loading: null }) },
    });
    expect(await screen.findByRole("link", { name: "Ir para o pagamento" })).toHaveAttribute(
      "href",
      expect.stringContaining("reference=PAY-0123456789ABCDEF0123"),
    );
  });

  it("trata compra de outra pessoa como inexistente", async () => {
    renderRoute(<PurchasePage />, {
      path: "/purchases/:purchaseId",
      url: "/purchases/p1",
      api: { purchase: vi.fn().mockRejectedValue(new ApiError(404, undefined, "Não encontrado.")) },
    });
    expect(await screen.findByRole("alert")).toHaveTextContent("Compra não encontrada.");
  });
});
