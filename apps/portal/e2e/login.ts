import { expect, type Page } from "@playwright/test";

/** Usuários do realm de desenvolvimento (infra/keycloak); senhas podem vir de variáveis de ambiente. */
export async function loginAs(page: Page, username: string, path: string) {
  await page.goto(path);
  await page.waitForURL(/\/realms\/transitflow\/protocol\/openid-connect\/auth/);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(process.env[`${username.toUpperCase()}_PASSWORD`] ?? `${username}-dev-password`);
  await page.locator("#kc-login").click();
  await expect(page.getByTestId("username")).toHaveText(username);
}
