import type { ReactNode } from "react";
import type { ApiError } from "../api/client";
import type { Tone } from "../format";

export function Badge({ tone, children }: { tone: Tone; children: ReactNode }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

export function ErrorMessage({ error, notFound }: { error: ApiError; notFound?: string }) {
  return (
    <div role="alert" className="alert alert-error">
      {error.status === 404 && notFound ? notFound : error.message}
    </div>
  );
}

export function Loading() {
  return (
    <p className="muted" role="status">
      Carregando…
    </p>
  );
}

export function PageHeader({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="page-header">
      <h1>{title}</h1>
      {children && <div className="page-actions">{children}</div>}
    </div>
  );
}
