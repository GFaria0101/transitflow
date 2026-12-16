import { useState, type FormEvent } from "react";
import { Link } from "react-router";
import { useApi } from "../api/ApiContext";
import type { ApiError } from "../api/client";
import type { Loading as LoadingRow } from "../api/types";
import { useQuery } from "../api/useQuery";
import { ErrorMessage, Loading, PageHeader } from "../components/ui";
import { formatDateTime } from "../format";

/** Carregamentos que esgotaram as tentativas ou falharam por regra de negócio. */
export function SupportPage() {
  const api = useApi();
  const loadings = useQuery(() => api.loadings("FAILED"), []);
  const [reprocessed, setReprocessed] = useState<string>();

  return (
    <section>
      <PageHeader title="Carregamentos com falha">
        <button className="button" onClick={loadings.reload}>
          Atualizar
        </button>
      </PageHeader>
      {reprocessed && (
        <p className="alert alert-ok" role="status">
          Carregamento {reprocessed.slice(0, 8)} enviado para nova tentativa.{" "}
          <Link to={`/support/audit/${reprocessed}`}>Ver auditoria</Link>
        </p>
      )}
      {loadings.loading && !loadings.data && <Loading />}
      {loadings.error && <ErrorMessage error={loadings.error} />}
      {loadings.data?.length === 0 && <p className="muted">Nenhum carregamento com falha.</p>}
      {!!loadings.data?.length && (
        <table>
          <thead>
            <tr>
              <th>Carregamento</th>
              <th>Compra</th>
              <th>Tentativas</th>
              <th>Último erro</th>
              <th>Atualizado</th>
              <th>
                <span className="sr-only">Ações</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {loadings.data.map((loading) => (
              <SupportRow
                key={loading.id}
                loading={loading}
                onReprocessed={() => {
                  setReprocessed(loading.id);
                  loadings.reload();
                }}
              />
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function SupportRow({ loading, onReprocessed }: { loading: LoadingRow; onReprocessed: () => void }) {
  const api = useApi();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<ApiError>();
  const [sending, setSending] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setSending(true);
    setError(undefined);
    try {
      await api.reprocess(loading.id, reason.trim());
      onReprocessed();
    } catch (e) {
      setError(e as ApiError);
      setSending(false);
    }
  };

  return (
    <>
      <tr>
        <td>
          <Link to={`/support/audit/${loading.id}`} title={loading.id}>
            <code>{loading.id.slice(0, 8)}</code>
          </Link>
        </td>
        <td>
          <Link to={`/purchases/${loading.purchaseId}`} title={loading.purchaseId}>
            <code>{loading.purchaseId.slice(0, 8)}</code>
          </Link>
        </td>
        <td>{loading.attempts}</td>
        <td>{loading.lastError ?? "—"}</td>
        <td>{formatDateTime(loading.updatedAt)}</td>
        <td>
          <button className="button small" onClick={() => setOpen(!open)} aria-expanded={open}>
            Reprocessar
          </button>
        </td>
      </tr>
      {open && (
        <tr className="inline-form-row">
          <td colSpan={6}>
            <form onSubmit={submit} className="inline-form">
              <label htmlFor={`reason-${loading.id}`}>Motivo do reprocessamento</label>
              <textarea
                id={`reason-${loading.id}`}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                maxLength={500}
                required
                rows={2}
              />
              {error && <ErrorMessage error={error} />}
              <button className="button primary" type="submit" disabled={sending || reason.trim() === ""}>
                {sending ? "Enviando…" : "Confirmar reprocessamento"}
              </button>
            </form>
          </td>
        </tr>
      )}
    </>
  );
}

export function AuditPage({ referenceId }: { referenceId: string }) {
  const api = useApi();
  const entries = useQuery(() => api.audit(referenceId), [referenceId]);
  return (
    <section>
      <PageHeader title="Auditoria" />
      <p className="muted">
        Referência <code>{referenceId}</code>
      </p>
      {entries.loading && <Loading />}
      {entries.error && <ErrorMessage error={entries.error} />}
      {entries.data?.length === 0 && <p className="muted">Nenhum registro para esta referência.</p>}
      {!!entries.data?.length && (
        <table>
          <thead>
            <tr>
              <th>Quando</th>
              <th>Quem</th>
              <th>Ação</th>
              <th>Motivo</th>
            </tr>
          </thead>
          <tbody>
            {entries.data.map((entry) => (
              <tr key={entry.id}>
                <td>{formatDateTime(entry.occurredAt)}</td>
                <td>{entry.actor}</td>
                <td>
                  <code>{entry.action}</code>
                </td>
                <td>{entry.reason ?? "—"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
