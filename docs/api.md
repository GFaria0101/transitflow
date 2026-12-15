# API

Base: `http://localhost:8080`. Erros seguem Problem Details ([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)) com um campo `code`. Valores monetários são strings decimais (`"40.00"`).

## Passageiro

| Método | Caminho | Descrição |
|---|---|---|
| `POST` | `/api/v1/users` | Cadastro mínimo (`externalId`, `displayName`). Some na fase 6 |
| `POST` | `/api/v1/users/{userId}/cards` | Emite um cartão virtual |
| `GET` | `/api/v1/users/{userId}/cards` | Cartões do usuário |
| `GET` | `/api/v1/cards/{cardId}` | Cartão e títulos carregados |
| `GET` | `/api/v1/cards/{cardId}/purchases` | Histórico de compras (50 mais recentes) |
| `GET` | `/api/v1/products` | Catálogo |
| `POST` | `/api/v1/purchases` | Cria a compra. Exige `Idempotency-Key` |
| `GET` | `/api/v1/purchases/{purchaseId}` | Compra com pagamento e carregamento |

### Criar compra

```http
POST /api/v1/purchases
Idempotency-Key: 6f1c3c0e-1d0a-4a43-9a8e-2b1f0b6f9d11
Content-Type: application/json

{ "cardId": "97afb710-23be-405d-a477-e3bcbef0807a", "productCode": "MONTHLY_PASS" }
```

| Resposta | Quando |
|---|---|
| `201 Created` | Compra criada |
| `200 OK` + `Idempotent-Replayed: true` | Mesma chave e mesmo pedido |
| `400` | Sem `Idempotency-Key` ou corpo inválido |
| `404` | Cartão ou produto inexistente |
| `422` `IDEMPOTENCY_KEY_REUSED` | Mesma chave com outro pedido |
| `422` `CARD_NOT_ACTIVE` | Cartão bloqueado |

```json
{
  "id": "32e259b4-87ec-4e43-a39d-6cf8933297cc",
  "cardId": "97afb710-23be-405d-a477-e3bcbef0807a",
  "productCode": "MONTHLY_PASS",
  "amount": "40.00",
  "currency": "EUR",
  "status": "PENDING_PAYMENT",
  "payment": { "providerReference": "PAY-1A2B3C4D5E6F7A8B9C0D", "status": "PENDING" },
  "loading": null
}
```

## Simulador de pagamentos

| Método | Caminho | Descrição |
|---|---|---|
| `POST` | `/api/v1/payment-provider/callbacks` | Resultado do pagamento |

```json
{ "eventId": "c0a8...", "providerReference": "PAY-1A2B3C4D5E6F7A8B9C0D", "result": "CONFIRMED" }
```

Resposta `200` com `outcome`:

| `outcome` | Significado |
|---|---|
| `APPLIED` | Resultado aplicado |
| `DUPLICATE` | `eventId` já processado |
| `IGNORED` | Pagamento já estava finalizado; `paymentStatus` traz o estado atual |

Referência desconhecida devolve `404` e o evento pode ser reenviado.

## Suporte

Até a fase 6, o ator é identificado pelo cabeçalho `X-Actor`.

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/support/loadings?status=FAILED&limit=50` | Carregamentos por estado |
| `POST` | `/api/v1/support/loadings/{loadingId}/reprocess` | Reprocessa um carregamento `FAILED`. Corpo: `{ "reason": "..." }` |
| `GET` | `/api/v1/support/audit?referenceId={id}` | Auditoria de uma operação |

## Operação

| Caminho | Descrição |
|---|---|
| `/actuator/health/liveness` | Processo vivo |
| `/actuator/health/readiness` | Pronto para receber tráfego. Inclui o banco, mas não o RabbitMQ: com o broker fora do ar a API continua vendendo e os eventos esperam na outbox |
| `:8081/actuator/health/readiness` | Readiness do `loading-processor` |
