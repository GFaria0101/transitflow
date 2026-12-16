# Regras de negócio

## Catálogo

| Código | Título | Preço | Validade |
|---|---|---|---|
| `MONTHLY_PASS` | Passe mensal | 40,00 EUR | 30 dias a partir do carregamento |
| `SINGLE_TRIP` | Viagem avulsa | 1,80 EUR | 1 viagem, válida por 365 dias |

Os preços são fictícios. O valor da compra é copiado do produto no momento da compra; alterar o preço depois não muda compras existentes.

## Estados

### Compra

```mermaid
stateDiagram-v2
  [*] --> PENDING_PAYMENT
  PENDING_PAYMENT --> PAID: pagamento confirmado
  PENDING_PAYMENT --> PAYMENT_DECLINED: pagamento recusado
  PAID --> COMPLETED: título carregado
  PAID --> LOADING_FAILED: tentativas esgotadas ou cartão bloqueado
  LOADING_FAILED --> PAID: reprocessamento pelo suporte
```

### Carregamento

```mermaid
stateDiagram-v2
  [*] --> PENDING: criado com a confirmação do pagamento
  PENDING --> COMPLETED
  PENDING --> RETRY_SCHEDULED: falha temporária
  RETRY_SCHEDULED --> COMPLETED
  RETRY_SCHEDULED --> RETRY_SCHEDULED: nova falha temporária
  RETRY_SCHEDULED --> FAILED: limite de tentativas
  PENDING --> FAILED: falha permanente
  FAILED --> RETRY_SCHEDULED: reprocessamento pelo suporte
```

## Idempotência da compra

- Toda compra exige o cabeçalho `Idempotency-Key` (até 100 caracteres).
- A chave é única por comprador (`unique (buyer_id, idempotency_key)`): pertence ao cliente que a gerou, e duas pessoas podem usar o mesmo valor sem conflito. A inserção usa `INSERT ... ON CONFLICT DO NOTHING`, então duas requisições simultâneas com a mesma chave criam no máximo uma compra.
- Junto com a chave é guardado um hash SHA-256 do pedido (cartão + produto).
  - Mesma chave e mesmo pedido: devolve a compra existente com `200` e `Idempotent-Replayed: true`.
  - Mesma chave e pedido diferente: `422 Unprocessable Content`.
- A primeira criação devolve `201 Created`.

## Acesso

- O passageiro só vê e compra com os próprios cartões. Cartão ou compra de outra pessoa responde `404`.
- O suporte consulta qualquer cartão e compra, mas não compra com o cartão de outra pessoa.
- Só o provedor de pagamentos (perfil `payment-provider`) envia resultados de pagamento.
- Só o administrador altera o catálogo; a mudança de preço vale para compras novas e fica na auditoria.

## Pagamento

- Cada compra tem um pagamento com uma referência única no simulador (`provider_reference`).
- O simulador avisa o resultado por callback com um `eventId` próprio.
- Só pagamentos `PENDING` mudam de estado. `CONFIRMED` e `DECLINED` são finais.

## Eventos repetidos ou fora de ordem

| Situação | Tratamento | Resposta |
|---|---|---|
| Mesmo `eventId` recebido de novo | Registrado em `processed_event`; a segunda entrega não faz nada | `DUPLICATE` |
| `eventId` novo para um pagamento já finalizado (ex.: confirmação repetida com outro id, ou recusa depois da confirmação) | A atualização é condicionada a `status = 'PENDING'`; nenhuma linha é alterada | `IGNORED`, com o estado atual |
| Callback para referência desconhecida | Transação desfeita, inclusive o registro do `eventId`, para que o simulador possa reenviar | `404` |
| Evento de carregamento entregue mais de uma vez | O processador registra o `eventId` em `processed_event` antes de agir | Segunda entrega ignorada |
| Carregamento executado duas vezes para a mesma compra | `loaded_product.purchase_id` é único e a inserção usa `ON CONFLICT DO NOTHING` | Um único título |

A ordem de chegada dos callbacks não é garantida pelo simulador. A regra é: **o primeiro resultado final aceito vence**. Depois disso, o pagamento só muda por uma ação manual auditada (ainda não implementada).

## Carregamento e novas tentativas

- O carregamento é criado na mesma transação que confirma o pagamento, junto com o evento `LoadingRequested` na tabela `outbox_event`.
- Falha temporária do sistema de cartões: `attempts + 1` e nova tentativa em `base × 2^(attempts-1)`, limitada a um teto. Padrão: base de 2 s, teto de 5 min, até 5 tentativas.
- Ao atingir o limite, o carregamento fica `FAILED` e a compra `LOADING_FAILED`.
- Cartão bloqueado é falha permanente: `FAILED` sem novas tentativas.
- Carregamentos de workers diferentes não colidem: a linha é travada com `SELECT ... FOR UPDATE SKIP LOCKED`.

## Reprocessamento

- Só carregamentos `FAILED` podem ser reprocessados.
- O pedido exige um motivo e o perfil `support`; o ator registrado é o usuário do token.
- O reprocessamento zera as tentativas, agenda uma nova execução imediata e grava uma linha em `audit_entry`, tudo na mesma transação.

## Validade do título

- `valid_from` é o instante do carregamento, não da compra.
- Passe mensal: `valid_until = valid_from + 30 dias`.
- Viagem avulsa: `trips_remaining = 1` e `valid_until = valid_from + 365 dias`.

## Dinheiro

- `NUMERIC(10,2)` no PostgreSQL e `BigDecimal` em Java. Nenhum valor monetário passa por `double`.
- Moeda em ISO 4217 (`EUR`), guardada em cada compra.

## Falhas de processamento

| Tipo | Exemplo | Tratamento |
|---|---|---|
| Negócio/integração | Sistema de cartões indisponível, cartão bloqueado | Gravado no carregamento (`RETRY_SCHEDULED` ou `FAILED`), visível na API de suporte |
| Técnica | Mensagem malformada, carregamento inexistente | 3 tentativas em memória e depois `loading.requested.dlq`, sem efeito no banco |

Detalhes no [ADR 0007](adr/0007-falha-de-negocio-x-falha-tecnica.md).
