import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { renderRoute } from "../test/render";
import { SupportPage } from "./SupportPage";

const failed = {
  id: "11111111-2222-3333-4444-555555555555",
  purchaseId: "99999999-8888-7777-6666-555555555555",
  status: "FAILED",
  attempts: 5,
  lastError: "RETRIES_EXHAUSTED",
  nextAttemptAt: null,
  createdAt: "2026-12-16T10:00:00Z",
  updatedAt: "2026-12-16T10:05:00Z",
  completedAt: null,
};

describe("SupportPage", () => {
  it("exige motivo e reprocessa o carregamento", async () => {
    const loadings = vi.fn().mockResolvedValueOnce([failed]).mockResolvedValue([]);
    const reprocess = vi.fn().mockResolvedValue({ ...failed, status: "RETRY_SCHEDULED" });
    renderRoute(<SupportPage />, { path: "/support", url: "/support", api: { loadings, reprocess }, auth: { roles: ["support"] } });
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Reprocessar" }));
    const confirm = screen.getByRole("button", { name: "Confirmar reprocessamento" });
    expect(confirm).toBeDisabled();
    await user.type(screen.getByLabelText("Motivo do reprocessamento"), "sistema de cartões normalizado");
    await user.click(confirm);

    await waitFor(() => expect(reprocess).toHaveBeenCalledWith(failed.id, "sistema de cartões normalizado"));
    expect(await screen.findByText(/enviado para nova tentativa/)).toBeInTheDocument();
    expect(await screen.findByText("Nenhum carregamento com falha.")).toBeInTheDocument();
  });
});
