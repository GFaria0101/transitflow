import { User, UserManager, WebStorageStateStore } from "oidc-client-ts";
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { config } from "../config";
import { rolesFromAccessToken, type Role } from "./roles";

export interface Auth {
  ready: boolean;
  authenticated: boolean;
  username?: string;
  roles: Role[];
  hasRole: (role: Role) => boolean;
  accessToken: () => string | undefined;
  login: (returnTo?: string) => Promise<void>;
  logout: () => Promise<void>;
  completeLogin: () => Promise<string>;
}

const AuthContext = createContext<Auth | null>(null);

function createUserManager(): UserManager {
  const origin = window.location.origin;
  // Authorization Code + PKCE (padrão do oidc-client-ts). Tokens ficam no sessionStorage da aba.
  return new UserManager({
    authority: config.authority,
    client_id: config.clientId,
    redirect_uri: `${origin}/callback`,
    post_logout_redirect_uri: `${origin}/`,
    scope: "openid profile",
    automaticSilentRenew: true,
    userStore: new WebStorageStateStore({ store: window.sessionStorage }),
  });
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [manager] = useState(createUserManager);
  const [user, setUser] = useState<User | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const loaded = (next: User) => setUser(next);
    const unloaded = () => setUser(null);
    manager.events.addUserLoaded(loaded);
    manager.events.addUserUnloaded(unloaded);
    manager.events.addSilentRenewError(unloaded);
    manager
      .getUser()
      .then((current) => setUser(current && !current.expired ? current : null))
      .finally(() => setReady(true));
    return () => {
      manager.events.removeUserLoaded(loaded);
      manager.events.removeUserUnloaded(unloaded);
      manager.events.removeSilentRenewError(unloaded);
    };
  }, [manager]);

  const login = useCallback(
    (returnTo?: string) =>
      manager.signinRedirect({ state: { returnTo: returnTo ?? window.location.pathname + window.location.search } }),
    [manager],
  );
  const logout = useCallback(() => manager.signoutRedirect(), [manager]);
  const completeLogin = useCallback(async () => {
    const signedIn = await manager.signinRedirectCallback();
    setUser(signedIn);
    const state = signedIn.state as { returnTo?: string } | undefined;
    return state?.returnTo && state.returnTo.startsWith("/") ? state.returnTo : "/";
  }, [manager]);

  const value = useMemo<Auth>(() => {
    const roles = rolesFromAccessToken(user?.access_token);
    return {
      ready,
      authenticated: user !== null,
      username: user?.profile.preferred_username,
      roles,
      hasRole: (role) => roles.includes(role),
      accessToken: () => user?.access_token,
      login,
      logout,
      completeLogin,
    };
  }, [user, ready, login, logout, completeLogin]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): Auth {
  const auth = useContext(AuthContext);
  if (!auth) {
    throw new Error("useAuth fora do AuthProvider");
  }
  return auth;
}

/** Para testes de componentes, sem Keycloak. */
export function TestAuthProvider({ value, children }: { value: Partial<Auth>; children: ReactNode }) {
  const roles = value.roles ?? [];
  const auth: Auth = {
    ready: true,
    authenticated: true,
    username: "teste",
    accessToken: () => "token-de-teste",
    login: async () => {},
    logout: async () => {},
    completeLogin: async () => "/",
    hasRole: (role) => roles.includes(role),
    ...value,
    roles,
  };
  return <AuthContext.Provider value={auth}>{children}</AuthContext.Provider>;
}
