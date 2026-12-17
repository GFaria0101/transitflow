import { expect, test, type Page } from "@playwright/test";
import { loginAs } from "./login";

async function issueCard(page: Page): Promise<string> {
  // Segue o cartão pela resposta da API, sem depender de quantos cartões a lista já tinha
  const created = page.waitForResponse((r) => r.url().endsWith("/api/v1/me/cards") && r.request().method() === "POST");
  await page.getByRole("button", { name: "Emitir cartão virtual" }).click();
  const card = (await (await created).json()) as { id: string; number: string };
  await page.getByRole("link", { name: `Cartão ${card.number}` }).click();
  await expect(page.getByRole("heading", { name: `Cartão ${card.number}` })).toBeVisible();
  return `/cards/${card.id}`;
}

async function buy(page: Page, product: RegExp) {
  await page.getByRole("link", { name: "Comprar título" }).click();
  await page.getByRole("radio", { name: product }).check();
  await page.getByRole("button", { name: /^Pagar/ }).click();
  await expect(page.getByRole("heading", { name: "Provedor de pagamentos" })).toBeVisible();
}

test("passageiro compra, paga no provedor e vê o título carregado", async ({ page }) => {
  await loginAs(page, "ana", "/cards");
  const cardPath = await issueCard(page);

  await buy(page, /Viagem avulsa/);
  await page.getByRole("button", { name: "Confirmar pagamento" }).click();

  await expect(page).toHaveURL(/\/purchases\//);
  await expect(page.getByTestId("purchase-status")).toHaveText("Concluída");
  await page.getByRole("link", { name: "ver cartão" }).click();
  await expect(page).toHaveURL(cardPath);
  await expect(page.getByRole("table", { name: "Títulos carregados" }).getByRole("cell", { name: "SINGLE_TRIP" })).toBeVisible();
  await expect(page.getByRole("table", { name: "Compras" }).getByText("Concluída")).toBeVisible();
});

test("pagamento recusado não carrega nada", async ({ page }) => {
  await loginAs(page, "ana", "/cards");
  await issueCard(page);

  await buy(page, /Passe mensal/);
  await page.getByRole("button", { name: "Recusar pagamento" }).click();

  await expect(page.getByTestId("purchase-status")).toHaveText("Pagamento recusado");
  await expect(page.getByText("Não iniciado")).toBeVisible();
});

test("outro passageiro não vê o cartão", async ({ browser }) => {
  const ana = await browser.newPage();
  await loginAs(ana, "ana", "/cards");
  const cardPath = await issueCard(ana);

  const bruno = await browser.newPage();
  await loginAs(bruno, "bruno", cardPath);
  await expect(bruno.getByRole("alert")).toHaveText("Cartão não encontrado.");
});

test("suporte vê a fila de falhas e não acessa a área do passageiro", async ({ page }) => {
  await loginAs(page, "carla", "/support");
  await expect(page.getByRole("heading", { name: "Carregamentos com falha" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Meus cartões" })).toHaveCount(0);

  await page.goto("/cards");
  await expect(page.getByRole("alert")).toHaveText("Seu perfil não tem acesso a esta página.");
});
