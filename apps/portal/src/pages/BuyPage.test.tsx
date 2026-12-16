import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { ApiError, type Api } from "../api/client";
import type { Mock } from "vitest";
import { product, renderRoute } from "../test/render";
import { BuyPage } from "./BuyPage";

const purchase = {
  id: "p1",
  cardId: "c1",
  productCode: "MONTHLY_PASS",
  amount: "40.00",
  currency: "EUR",
  status: "PENDING_PAYMENT",
  payment: { providerReference: "PAY-0123456789ABCDEF0123", status: "PENDING" },
  loading: null,
};

function setup(createPurchase: Mock<Api["createPurchase"]>) {
  const redirect = vi.fn();
  renderRoute(<BuyPage redirect={redirect} />, {
    path: "/cards/:cardId/buy",
    url: "/cards/c1/buy",
    api: {
      products: vi.fn().mockResolvedValue([product("MONTHLY_PASS", "40.00"), product("SINGLE_TRIP", "1.80")]),
      card: vi.fn().mockResolvedValue({ card: { id: "c1", number: "TF1000000001", status: "ACTIVE" }, products: [] }),
      createPurchase,
    },
  });
  return redirect;
}

describe("BuyPage", () => {
  it("reaproveita a Idempotency-Key ao tentar de novo depois de falha de rede", async () => {
    const createPurchase = vi
      .fn<Api["createPurchase"]>()
      .mockRejectedValueOnce(new ApiError(0, "NETWORK", "Não foi possível falar com o servidor."))
      .mockResolvedValueOnce({ purchase: purchase as never, replayed: true });
    const redirect = setup(createPurchase);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("radio", { name: /Passe mensal/ }));
    await user.click(screen.getByRole("button", { name: /Pagar/ }));
    expect(await screen.findByRole("alert")).toHaveTextContent("não foi duplicada");
    await user.click(screen.getByRole("button", { name: "Tentar novamente" }));

    await waitFor(() => expect(redirect).toHaveBeenCalledOnce());
    const [first, second] = createPurchase.mock.calls;
    expect(second![0]).toBe(first![0]);
    expect(redirect.mock.calls[0]![0]).toContain("reference=PAY-0123456789ABCDEF0123");
    expect(redirect.mock.calls[0]![0]).toContain(encodeURIComponent("/purchases/p1"));
  });

  it("gera outra chave quando o produto muda", async () => {
    const createPurchase = vi.fn<Api["createPurchase"]>().mockRejectedValue(new ApiError(503, undefined, "Indisponível"));
    setup(createPurchase);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("radio", { name: /Passe mensal/ }));
    await user.click(screen.getByRole("button", { name: /Pagar/ }));
    await screen.findByRole("button", { name: "Tentar novamente" });
    await user.click(screen.getByRole("radio", { name: /Viagem avulsa/ }));
    await user.click(screen.getByRole("button", { name: /Pagar/ }));

    await waitFor(() => expect(createPurchase).toHaveBeenCalledTimes(2));
    const [first, second] = createPurchase.mock.calls;
    expect(second![0]).not.toBe(first![0]);
    expect(second![2]).toBe("SINGLE_TRIP");
  });

  it("não oferece repetir quando o pedido foi recusado pela regra de negócio", async () => {
    setup(vi.fn<Api["createPurchase"]>().mockRejectedValue(new ApiError(422, "CARD_NOT_ACTIVE", "Cartão bloqueado")));
    const user = userEvent.setup();

    await user.click(await screen.findByRole("radio", { name: /Viagem avulsa/ }));
    await user.click(screen.getByRole("button", { name: /Pagar/ }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Cartão bloqueado");
    expect(screen.queryByRole("button", { name: "Tentar novamente" })).not.toBeInTheDocument();
  });
});
