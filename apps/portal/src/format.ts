import type { CardStatus, LoadingStatus, PurchaseStatus } from "./api/types";

const dateTime = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short", timeStyle: "short" });
const date = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short" });

export const formatMoney = (amount: string, currency: string) =>
  new Intl.NumberFormat("pt-BR", { style: "currency", currency }).format(Number(amount));

export const formatDateTime = (iso: string | null | undefined) => (iso ? dateTime.format(new Date(iso)) : "—");
export const formatDate = (iso: string | null | undefined) => (iso ? date.format(new Date(iso)) : "—");

export const purchaseStatusLabel: Record<PurchaseStatus, string> = {
  PENDING_PAYMENT: "Aguardando pagamento",
  PAYMENT_DECLINED: "Pagamento recusado",
  PAID: "Pago, carregando no cartão",
  COMPLETED: "Concluída",
  LOADING_FAILED: "Falha no carregamento",
};

export const loadingStatusLabel: Record<LoadingStatus, string> = {
  PENDING: "Na fila",
  RETRY_SCHEDULED: "Nova tentativa agendada",
  COMPLETED: "Carregado",
  FAILED: "Falhou",
};

export const cardStatusLabel: Record<CardStatus, string> = {
  ACTIVE: "Ativo",
  BLOCKED: "Bloqueado",
};

export type Tone = "ok" | "warn" | "error" | "neutral";

export const purchaseTone = (status: PurchaseStatus): Tone =>
  status === "COMPLETED" ? "ok" : status === "PAYMENT_DECLINED" || status === "LOADING_FAILED" ? "error" : "warn";
