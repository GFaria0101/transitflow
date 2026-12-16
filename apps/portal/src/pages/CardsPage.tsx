import { useState } from "react";
import { Link } from "react-router";
import { useApi } from "../api/ApiContext";
import type { ApiError } from "../api/client";
import { useQuery } from "../api/useQuery";
import { Badge, ErrorMessage, Loading, PageHeader } from "../components/ui";
import { cardStatusLabel, formatDate } from "../format";

export function CardsPage() {
  const api = useApi();
  const cards = useQuery(() => api.myCards(), []);
  const [issuing, setIssuing] = useState(false);
  const [issueError, setIssueError] = useState<ApiError>();

  const issue = async () => {
    setIssuing(true);
    setIssueError(undefined);
    try {
      await api.issueCard();
      cards.reload();
    } catch (e) {
      setIssueError(e as ApiError);
    } finally {
      setIssuing(false);
    }
  };

  return (
    <section>
      <PageHeader title="Meus cartões">
        <button className="button primary" onClick={issue} disabled={issuing}>
          {issuing ? "Emitindo…" : "Emitir cartão virtual"}
        </button>
      </PageHeader>
      {issueError && <ErrorMessage error={issueError} />}
      {cards.loading && !cards.data && <Loading />}
      {cards.error && <ErrorMessage error={cards.error} />}
      {cards.data?.length === 0 && <p className="muted">Você ainda não tem cartões. Emita um cartão virtual para começar.</p>}
      <ul className="card-list">
        {cards.data?.map((card) => (
          <li key={card.id}>
            <Link to={`/cards/${card.id}`} className="transit-card" aria-label={`Cartão ${card.number}`}>
              <span className="transit-card-brand">TransitFlow</span>
              <span className="transit-card-number">{card.number}</span>
              <span className="transit-card-footer">
                <Badge tone={card.status === "ACTIVE" ? "ok" : "error"}>{cardStatusLabel[card.status]}</Badge>
                <span>desde {formatDate(card.createdAt)}</span>
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
