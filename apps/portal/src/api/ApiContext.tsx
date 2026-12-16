import { createContext, useContext, useMemo, type ReactNode } from "react";
import { useAuth } from "../auth/AuthContext";
import { createApi, type Api } from "./client";

const ApiContext = createContext<Api | null>(null);

export function ApiProvider({ children, api }: { children: ReactNode; api?: Api }) {
  const auth = useAuth();
  const value = useMemo(() => api ?? createApi(auth.accessToken), [api, auth.accessToken]);
  return <ApiContext.Provider value={value}>{children}</ApiContext.Provider>;
}

export function useApi(): Api {
  const api = useContext(ApiContext);
  if (!api) {
    throw new Error("useApi fora do ApiProvider");
  }
  return api;
}
