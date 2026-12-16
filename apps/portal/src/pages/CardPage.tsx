import { Link, useParams } from "react-router";
import { useApi } from "../api/ApiContext";
import { useQuery } from "../api/useQuery";
import { useAuth } from "../auth/AuthContext";
import { Badge, ErrorMessage, Loading, PageHeader } from "../components/ui";
import { cardStatusLabel, formatDateTime, formatMoney, purchaseStatusLabel, purchaseTone } from "../format";

export function CardPage() {
  const { cardId = "" } = useParams();
  const api = useApi();
  const auth = useAuth();
  const details = useQuery(() => api.card(cardId), [cardId]);
  const purchases = useQuery(() => api.cardPurchases(cardId), [cardId]);

  if (details.loading && !details.data) return <Loading />;
  if (details.error) return <ErrorMessage error={details.error} notFound="Cartão não encontrado." />;
  if (!details.data) return null;
  const { card, products } = details.data;
  const canBuy = auth.hasRole("passenger") && card.status === "ACTIVE";

  return (
    <section>
      <PageHeader title={`Cartão ${card.number}`}>
        <Badge tone={card.status === "ACTIVE" ? "ok" : "error"}>{cardStatusLabel[card.status]}</Badge>
        {canBuy && (
          <Link className="button primary" to={`/cards/${card.id}/buy`}>
            Comprar título
          </Link>
        )}
      </PageHeader>

      <h2 id="loaded-products">Títulos carregados</h2>
      {products.length === 0 ? (
        <p className="muted">Nenhum título carregado.</p>
      ) : (
        <table aria-labelledby="loaded-products">
          <thead>
            <tr>
              <th>Produto</th>
              <th>Válido de</th>
              <th>Até</th>
              <th>Viagens</th>
            </tr>
          </thead>
          <tbody>
            {products.map((product) => (
              <tr key={product.id}>
                <td>{product.productCode}</td>
                <td>{formatDateTime(product.validFrom)}</td>
                <td>{formatDateTime(product.validUntil)}</td>
                <td>{product.tripsRemaining ?? "ilimitadas"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      <h2 id="card-purchases">Compras</h2>
      {purchases.error && <ErrorMessage error={purchases.error} />}
      {purchases.data?.length === 0 && <p className="muted">Nenhuma compra.</p>}
      {!!purchases.data?.length && (
        <table aria-labelledby="card-purchases">
          <thead>
            <tr>
              <th>Data</th>
              <th>Produto</th>
              <th>Valor</th>
              <th>Estado</th>
            </tr>
          </thead>
          <tbody>
            {purchases.data.map((purchase) => (
              <tr key={purchase.id}>
                <td>
                  <Link to={`/purchases/${purchase.id}`}>{formatDateTime(purchase.createdAt)}</Link>
                </td>
                <td>{purchase.productCode}</td>
                <td>{formatMoney(purchase.amount, purchase.currency)}</td>
                <td>
                  <Badge tone={purchaseTone(purchase.status)}>{purchaseStatusLabel[purchase.status]}</Badge>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
