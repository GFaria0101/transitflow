import { Navigate } from "react-router";
import { useApi } from "../api/ApiContext";
import { useQuery } from "../api/useQuery";
import { useAuth } from "../auth/AuthContext";
import { ErrorMessage, Loading } from "../components/ui";
import { formatMoney } from "../format";

/** Página inicial: catálogo público para visitantes; quem entrou vai para a sua área. */
export function HomePage() {
  const auth = useAuth();
  if (auth.authenticated) {
    if (auth.hasRole("passenger")) return <Navigate to="/cards" replace />;
    if (auth.hasRole("support")) return <Navigate to="/support" replace />;
  }
  return <Catalog onLogin={() => auth.login("/")} authenticated={auth.authenticated} />;
}

function Catalog({ onLogin, authenticated }: { onLogin: () => void; authenticated: boolean }) {
  const api = useApi();
  const products = useQuery(() => api.products(), []);
  return (
    <section>
      <div className="hero">
        <h1>Títulos de transporte no seu cartão</h1>
        <p>Compre passes e viagens avulsas e acompanhe o carregamento no cartão em tempo real.</p>
        {!authenticated && (
          <button className="button primary" onClick={onLogin}>
            Entrar
          </button>
        )}
        {authenticated && (
          <p className="alert" role="status">
            Seu perfil não tem uma área neste portal.
          </p>
        )}
      </div>
      <h2>Catálogo</h2>
      {products.loading && <Loading />}
      {products.error && <ErrorMessage error={products.error} />}
      <div className="grid">
        {products.data
          ?.filter((p) => p.active)
          .map((product) => (
            <article key={product.code} className="panel product">
              <h3>{product.name}</h3>
              <p className="price">{formatMoney(product.price, product.currency)}</p>
              <p className="muted">{describeProduct(product.validityDays, product.trips)}</p>
            </article>
          ))}
      </div>
    </section>
  );
}

export function describeProduct(validityDays: number | null, trips: number | null): string {
  const parts = [];
  if (trips !== null) parts.push(trips === 1 ? "1 viagem" : `${trips} viagens`);
  if (validityDays !== null) parts.push(`válido por ${validityDays} dias`);
  return parts.join(", ") || "—";
}
