import { useEffect, useRef, useState, type ReactNode } from "react";
import { Link, NavLink, Route, Routes, useLocation, useNavigate, useParams } from "react-router";
import { useAuth } from "./auth/AuthContext";
import { config } from "./config";
import type { Role } from "./auth/roles";
import { Loading } from "./components/ui";
import { BuyPage } from "./pages/BuyPage";
import { CardPage } from "./pages/CardPage";
import { CardsPage } from "./pages/CardsPage";
import { HomePage } from "./pages/HomePage";
import { PurchasePage } from "./pages/PurchasePage";
import { AuditPage, SupportPage } from "./pages/SupportPage";

export function App() {
  const auth = useAuth();
  if (!auth.ready) return <Loading />;
  return (
    <>
      <Header />
      <main>
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/callback" element={<LoginCallback />} />
          <Route path="/cards" element={<RequireRole roles={["passenger"]}><CardsPage /></RequireRole>} />
          <Route path="/cards/:cardId" element={<RequireRole roles={["passenger", "support"]}><CardPage /></RequireRole>} />
          <Route path="/cards/:cardId/buy" element={<RequireRole roles={["passenger"]}><BuyPage /></RequireRole>} />
          <Route
            path="/purchases/:purchaseId"
            element={<RequireRole roles={["passenger", "support"]}><PurchasePage /></RequireRole>}
          />
          <Route path="/support" element={<RequireRole roles={["support"]}><SupportPage /></RequireRole>} />
          <Route path="/support/audit/:referenceId" element={<RequireRole roles={["support"]}><AuditRoute /></RequireRole>} />
          <Route path="*" element={<p>Página não encontrada. <Link to="/">Voltar ao início</Link></p>} />
        </Routes>
      </main>
      <footer className="footer muted">TransitFlow {config.version}</footer>
    </>
  );
}

function Header() {
  const auth = useAuth();
  return (
    <header className="topbar">
      <Link to="/" className="brand">
        <span className="brand-mark" aria-hidden="true" />
        TransitFlow
      </Link>
      <nav aria-label="Principal">
        {auth.hasRole("passenger") && <NavLink to="/cards">Meus cartões</NavLink>}
        {auth.hasRole("support") && <NavLink to="/support">Suporte</NavLink>}
      </nav>
      <div className="session">
        {auth.authenticated ? (
          <>
            <span className="muted" data-testid="username">
              {auth.username}
            </span>
            <button className="button small" onClick={() => auth.logout()}>
              Sair
            </button>
          </>
        ) : (
          <button className="button small primary" onClick={() => auth.login()}>
            Entrar
          </button>
        )}
      </div>
    </header>
  );
}

/** Pede login se não houver sessão; recusa se o perfil não tiver acesso. A API faz a mesma verificação. */
function RequireRole({ roles, children }: { roles: Role[]; children: ReactNode }) {
  const auth = useAuth();
  const location = useLocation();
  useEffect(() => {
    if (!auth.authenticated) void auth.login(location.pathname + location.search);
  }, [auth, location]);
  if (!auth.authenticated) return <Loading />;
  if (!roles.some(auth.hasRole)) {
    return (
      <p role="alert" className="alert alert-error">
        Seu perfil não tem acesso a esta página.
      </p>
    );
  }
  return <>{children}</>;
}

function LoginCallback() {
  const auth = useAuth();
  const navigate = useNavigate();
  const [error, setError] = useState<string>();
  const started = useRef(false);
  useEffect(() => {
    // O código de autorização só pode ser trocado uma vez (o StrictMode executa efeitos duas vezes)
    if (started.current) return;
    started.current = true;
    auth
      .completeLogin()
      .then((returnTo) => navigate(returnTo, { replace: true }))
      .catch((e: unknown) => setError(String(e)));
  }, [auth, navigate]);
  return error ? (
    <p role="alert" className="alert alert-error">
      Falha no login: {error}. <Link to="/">Voltar ao início</Link>
    </p>
  ) : (
    <Loading />
  );
}

function AuditRoute() {
  const { referenceId = "" } = useParams();
  return <AuditPage referenceId={referenceId} />;
}
