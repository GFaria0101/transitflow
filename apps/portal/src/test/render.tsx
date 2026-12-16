import { render } from "@testing-library/react";
import type { ReactNode } from "react";
import { MemoryRouter, Route, Routes } from "react-router";
import { ApiProvider } from "../api/ApiContext";
import type { Api } from "../api/client";
import { TestAuthProvider, type Auth } from "../auth/AuthContext";

/** Renderiza uma rota com uma API falsa (só os métodos usados) e um usuário de teste. */
export function renderRoute(
  element: ReactNode,
  { path, url, api, auth = { roles: ["passenger"] } }: { path: string; url: string; api: Partial<Api>; auth?: Partial<Auth> },
) {
  return render(
    <TestAuthProvider value={auth}>
      <ApiProvider api={api as Api}>
        <MemoryRouter initialEntries={[url]}>
          <Routes>
            <Route path={path} element={element} />
          </Routes>
        </MemoryRouter>
      </ApiProvider>
    </TestAuthProvider>,
  );
}

export const product = (code: string, price: string) => ({
  id: code,
  code,
  name: code === "MONTHLY_PASS" ? "Passe mensal" : "Viagem avulsa",
  price,
  currency: "EUR",
  validityDays: 30,
  trips: null,
  active: true,
});
