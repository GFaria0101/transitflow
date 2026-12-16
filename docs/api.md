# API

Base: `http://localhost:8080`. Erros seguem Problem Details ([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)) com um campo `code`. Valores monetários são strings decimais (`"40.00"`).

## Autenticação

Todas as rotas, exceto o catálogo e o health, exigem `Authorization: Bearer <token>` emitido pelo Keycloak do realm `transitflow`, com `transitflow-api` no `aud` ([ADR 0008](adr/0008-keycloak-e-autorizacao.md)).

```bash
# Passageiro (cliente de desenvolvimento transitflow-cli)
curl -s -d grant_type=password -d client_id=transitflow-cli -d username=ana -d password=<senha> \
  http://localhost:8180/realms/transitflow/protocol/openid-connect/token

# Simulador de pagamentos (client credentials)
curl -s -d grant_type=client_credentials -d client_id=payment-simulator -d client_secret=<segredo> \
  http://localhost:8180/realms/transitflow/protocol/openid-connect/token
```

Usuários e segredos de desenvolvimento: [infra/keycloak](../infra/keycloak/README.md).

| Resposta | Quando |
|---|---|
| `401` | Sem token, token expirado, assinatura inválida, emissor ou audiência errados |
| `403` | Token válido, perfil sem acesso à rota |
| `404` | Recurso inexistente **ou de outra pessoa** (não revela se existe) |

## Passageiro (`passenger`)

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/me` | Usuário atual; criado no primeiro acesso a partir do token |
| `POST` | `/api/v1/me/cards` | Emite um cartão virtual |
| `GET` | `/api/v1/me/cards` | Cartões do usuário |
| `GET` | `/api/v1/cards/{cardId}` | Cartão e títulos carregados (também `support`) |
| `GET` | `/api/v1/cards/{cardId}/purchases` | Histórico de compras, 50 mais recentes (também `support`) |
| `POST` | `/api/v1/purchases` | Cria a compra com um cartão próprio. Exige `Idempotency-Key` |
| `GET` | `/api/v1/purchases/{purchaseId}` | Compra com pagamento e carregamento (também `support`) |

## Público

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/products` | Catálogo |

### Criar compra

```http
POST /api/v1/purchases
Authorization: Bearer eyJ...
Idempotency-Key: 6f1c3c0e-1d0a-4a43-9a8e-2b1f0b6f9d11
Content-Type: application/json

{ "cardId": "97afb710-23be-405d-a477-e3bcbef0807a", "productCode": "MONTHLY_PASS" }
```

| Resposta | Quando |
|---|---|
| `201 Created` | Compra criada |
| `200 OK` + `Idempotent-Replayed: true` | Mesma chave e mesmo pedido, do mesmo comprador |
| `400` | Sem `Idempotency-Key` ou corpo inválido |
| `404` | Cartão inexistente ou de outra pessoa; produto inexistente ou inativo |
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

## Provedor de pagamentos (`payment-provider`)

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

## Suporte (`support`)

O ator registrado na auditoria é o `preferred_username` do token.

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/api/v1/support/loadings?status=FAILED&limit=50` | Carregamentos por estado |
| `POST` | `/api/v1/support/loadings/{loadingId}/reprocess` | Reprocessa um carregamento `FAILED`. Corpo: `{ "reason": "..." }` |
| `GET` | `/api/v1/support/audit?referenceId={id}` | Auditoria de uma operação |

## Administrador (`admin`)

| Método | Caminho | Descrição |
|---|---|---|
| `PATCH` | `/api/v1/admin/products/{code}` | Altera `price` e/ou `active`. Corpo exige `reason`; a mudança vai para a auditoria e vale só para compras novas |

## Operação

| Caminho | Descrição |
|---|---|
| `/actuator/health/liveness` | Processo vivo |
| `/actuator/health/readiness` | Pronto para receber tráfego. Inclui o banco, mas não o RabbitMQ: com o broker fora do ar a API continua vendendo e os eventos esperam na outbox |
| `:8081/actuator/health/readiness` | Readiness do `loading-processor` |
