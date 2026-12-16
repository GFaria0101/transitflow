import { Link, useParams } from "react-router";
import { useApi } from "../api/ApiContext";
import { useQuery } from "../api/useQuery";
import { FINAL_PURCHASE_STATUSES, type Purchase } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Badge, ErrorMessage, Loading, PageHeader } from "../components/ui";
import { formatDateTime, formatMoney, loadingStatusLabel, purchaseStatusLabel, purchaseTone, type Tone } from "../format";
import { checkoutUrl } from "../payment";

/** Acompanha a compra até um estado final, consultando a API a cada segundo. */
export function PurchasePage({ pollMs = 1000 }: { pollMs?: number }) {
  const { purchaseId = "" } = useParams();
  const api = useApi();
  const auth = useAuth();
  const query = useQuery(() => api.purchase(purchaseId), [purchaseId], {
    pollMs,
    keepPolling: (p) => !FINAL_PURCHASE_STATUSES.includes(p.status),
  });

  if (query.loading && !query.data) return <Loading />;
  if (query.error && !query.data) return <ErrorMessage error={query.error} notFound="Compra não encontrada." />;
  const purchase = query.data;
  if (!purchase) return null;
  const final = FINAL_PURCHASE_STATUSES.includes(purchase.status);

  return (
    <section className="narrow">
      <PageHeader title="Compra">
        <Badge tone={purchaseTone(purchase.status)}>
          <span data-testid="purchase-status">{purchaseStatusLabel[purchase.status]}</span>
        </Badge>
      </PageHeader>
      <dl className="facts">
        <dt>Produto</dt>
        <dd>{purchase.productCode}</dd>
        <dt>Valor</dt>
        <dd>{formatMoney(purchase.amount, purchase.currency)}</dd>
        <dt>Cartão</dt>
        <dd>
          <Link to={`/cards/${purchase.cardId}`}>ver cartão</Link>
        </dd>
        <dt>Criada em</dt>
        <dd>{formatDateTime(purchase.createdAt)}</dd>
      </dl>

      <ol className="timeline" aria-label="Andamento da compra">
        <Step title="Pedido registrado" tone="ok" />
        <Step title="Pagamento" tone={paymentTone(purchase)} detail={paymentDetail(purchase)} />
        <Step title="Carregamento no cartão" tone={loadingTone(purchase)} detail={loadingDetail(purchase)} />
      </ol>

      {purchase.status === "PENDING_PAYMENT" && auth.hasRole("passenger") && (
        <a className="button primary wide" href={checkoutUrl(purchase)}>
          Ir para o pagamento
        </a>
      )}
      {purchase.status === "LOADING_FAILED" && (
        <p className="alert alert-error">
          Não foi possível carregar o título. O pagamento está registrado e o suporte pode reprocessar o carregamento.
        </p>
      )}
      {!final && purchase.status !== "PENDING_PAYMENT" && (
        <p className="muted" role="status">
          Atualizando automaticamente…
        </p>
      )}
    </section>
  );
}

function Step({ title, tone, detail }: { title: string; tone: Tone; detail?: string }) {
  return (
    <li className={`step step-${tone}`}>
      <span className="step-title">{title}</span>
      {detail && <span className="step-detail">{detail}</span>}
    </li>
  );
}

function paymentTone(p: Purchase): Tone {
  if (p.status === "PENDING_PAYMENT") return "neutral";
  return p.status === "PAYMENT_DECLINED" ? "error" : "ok";
}

function paymentDetail(p: Purchase): string {
  if (p.status === "PENDING_PAYMENT") return `Aguardando confirmação (${p.payment?.providerReference ?? "—"})`;
  return p.status === "PAYMENT_DECLINED" ? "Recusado pelo provedor" : "Confirmado";
}

function loadingTone(p: Purchase): Tone {
  switch (p.loading?.status) {
    case "COMPLETED":
      return "ok";
    case "FAILED":
      return "error";
    case "PENDING":
    case "RETRY_SCHEDULED":
      return "warn";
    default:
      return "neutral";
  }
}

function loadingDetail(p: Purchase): string | undefined {
  const loading = p.loading;
  if (!loading) return p.status === "PAYMENT_DECLINED" ? "Não iniciado" : "Aguardando pagamento";
  const parts = [loadingStatusLabel[loading.status]];
  if (loading.attempts > 0) parts.push(`${loading.attempts} tentativa${loading.attempts > 1 ? "s" : ""}`);
  if (loading.status === "RETRY_SCHEDULED" && loading.nextAttemptAt) {
    parts.push(`próxima às ${formatDateTime(loading.nextAttemptAt)}`);
  }
  if (loading.lastError && loading.status !== "COMPLETED") parts.push(loading.lastError);
  return parts.join(" · ");
}
