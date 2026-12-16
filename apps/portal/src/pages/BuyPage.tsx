import { useState } from "react";
import { Link, useParams } from "react-router";
import { useApi } from "../api/ApiContext";
import { ApiError } from "../api/client";
import { useQuery } from "../api/useQuery";
import { ErrorMessage, Loading, PageHeader } from "../components/ui";
import { formatMoney } from "../format";
import { checkoutUrl } from "../payment";
import { describeProduct } from "./HomePage";

interface Attempt {
  key: string;
  productCode: string;
}

/**
 * Compra de um título. A {@code Idempotency-Key} é criada na primeira tentativa e reaproveitada se
 * o passageiro tentar de novo depois de uma falha de rede ou do servidor: se a primeira requisição
 * chegou a criar a compra, a API devolve a mesma compra em vez de cobrar duas vezes. Trocar de
 * produto é outro pedido e gera outra chave.
 */
export function BuyPage({ redirect = (url: string) => window.location.assign(url) }: { redirect?: (url: string) => void }) {
  const { cardId = "" } = useParams();
  const api = useApi();
  const products = useQuery(() => api.products(), []);
  const card = useQuery(() => api.card(cardId), [cardId]);
  const [selected, setSelected] = useState<string>();
  const [attempt, setAttempt] = useState<Attempt>();
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<ApiError>();

  const select = (code: string) => {
    setSelected(code);
    setError(undefined);
    if (attempt?.productCode !== code) setAttempt(undefined);
  };

  const submit = async () => {
    if (!selected) return;
    const current = attempt?.productCode === selected ? attempt : { key: crypto.randomUUID(), productCode: selected };
    setAttempt(current);
    setSubmitting(true);
    setError(undefined);
    try {
      const { purchase } = await api.createPurchase(current.key, cardId, current.productCode);
      redirect(checkoutUrl(purchase));
    } catch (e) {
      setError(e instanceof ApiError ? e : new ApiError(0, undefined, String(e)));
      setSubmitting(false);
    }
  };

  if (card.error) return <ErrorMessage error={card.error} notFound="Cartão não encontrado." />;
  if (products.loading || card.loading) return <Loading />;
  const retryable = error && (error.network || error.status >= 500);
  const chosen = products.data?.find((p) => p.code === selected);

  return (
    <section className="narrow">
      <PageHeader title="Comprar título" />
      <p className="muted">
        Cartão <Link to={`/cards/${cardId}`}>{card.data?.card.number}</Link>
      </p>
      <fieldset className="choices" disabled={submitting}>
        <legend>Produto</legend>
        {products.data
          ?.filter((p) => p.active)
          .map((product) => (
            <label key={product.code} className={`choice ${selected === product.code ? "selected" : ""}`}>
              <input
                type="radio"
                name="product"
                value={product.code}
                checked={selected === product.code}
                onChange={() => select(product.code)}
              />
              <span className="choice-title">{product.name}</span>
              <span className="choice-detail">{describeProduct(product.validityDays, product.trips)}</span>
              <span className="choice-price">{formatMoney(product.price, product.currency)}</span>
            </label>
          ))}
      </fieldset>
      {error && (
        <div role="alert" className="alert alert-error">
          {error.message}
          {retryable && " A compra não foi duplicada: tentar de novo reaproveita o mesmo pedido."}
        </div>
      )}
      <button className="button primary wide" onClick={submit} disabled={!selected || submitting}>
        {submitting
          ? "Enviando…"
          : retryable
            ? "Tentar novamente"
            : chosen
              ? `Pagar ${formatMoney(chosen.price, chosen.currency)}`
              : "Escolha um produto"}
      </button>
    </section>
  );
}
