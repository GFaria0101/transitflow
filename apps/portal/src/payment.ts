import type { Purchase } from "./api/types";
import { config } from "./config";

/**
 * Endereço da página de pagamento do provedor (simulado). O provedor devolve o passageiro para a
 * página da compra; o resultado chega à API pelo callback, não por este retorno.
 */
export function checkoutUrl(purchase: Purchase, origin = window.location.origin): string {
  const params = new URLSearchParams({
    reference: purchase.payment?.providerReference ?? "",
    amount: purchase.amount,
    currency: purchase.currency,
    return: `${origin}/purchases/${purchase.id}`,
  });
  return `${config.paymentCheckoutUrl}?${params}`;
}
