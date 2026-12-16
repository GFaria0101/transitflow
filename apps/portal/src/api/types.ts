export type CardStatus = "ACTIVE" | "BLOCKED";
export type PurchaseStatus = "PENDING_PAYMENT" | "PAYMENT_DECLINED" | "PAID" | "COMPLETED" | "LOADING_FAILED";
export type LoadingStatus = "PENDING" | "RETRY_SCHEDULED" | "COMPLETED" | "FAILED";

export interface Me {
  id: string;
  username: string;
}

export interface Card {
  id: string;
  number: string;
  status: CardStatus;
  createdAt: string;
}

export interface LoadedProduct {
  id: string;
  productCode: string;
  purchaseId: string;
  validFrom: string;
  validUntil: string;
  tripsRemaining: number | null;
  loadedAt: string;
}

export interface CardDetails {
  card: Card;
  products: LoadedProduct[];
}

export interface Product {
  id: string;
  code: string;
  name: string;
  price: string;
  currency: string;
  validityDays: number | null;
  trips: number | null;
  active: boolean;
}

export interface Purchase {
  id: string;
  cardId: string;
  productCode: string;
  amount: string;
  currency: string;
  status: PurchaseStatus;
  createdAt: string;
  updatedAt: string;
  payment: { providerReference: string; status: string } | null;
  loading: {
    id: string;
    status: LoadingStatus;
    attempts: number;
    lastError: string | null;
    nextAttemptAt: string | null;
    completedAt: string | null;
  } | null;
}

export interface Loading {
  id: string;
  purchaseId: string;
  status: LoadingStatus;
  attempts: number;
  nextAttemptAt: string | null;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
}

export interface AuditEntry {
  id: number;
  actor: string;
  action: string;
  referenceType: string;
  referenceId: string;
  reason: string | null;
  occurredAt: string;
}

export const FINAL_PURCHASE_STATUSES: PurchaseStatus[] = ["COMPLETED", "PAYMENT_DECLINED", "LOADING_FAILED"];
