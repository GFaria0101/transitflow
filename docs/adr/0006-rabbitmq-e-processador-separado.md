# 0006 - RabbitMQ e processador de carregamentos separado

**Estado:** Aceita · Substitui [0005](0005-entrega-em-processo-antes-do-broker.md)

## Contexto

Com a entrega em processo, a API e o carregamento falhavam juntos: não era possível parar, escalar ou atualizar o processamento sem afetar as vendas. O carregamento depende de um sistema externo lento e instável (o sistema de cartões), e o volume de carregamentos não acompanha necessariamente o volume de requisições da API.

## Decisão

- **Broker:** RabbitMQ 4. Exchange `transitflow.events` (topic); a routing key é o tipo do evento.
- **Fila:** `loading.requested`, durável e do tipo quorum (replicada quando houver cluster), com dead-letter para `transitflow.events.dlx` → `loading.requested.dlq`.
- **Publicação:** o relay da outbox publica com *publisher confirms* e `mandatory`. O evento só é marcado como publicado depois do ack; nack, mensagem sem rota e timeout contam como falha e o evento continua pendente.
- **Mensagem:** `messageId` = `eventId` da outbox (chave de deduplicação), `type` = tipo do evento, cabeçalho `aggregate-id`, entrega persistente, corpo JSON.
- **Processador:** nova aplicação `apps/loading-processor`. Consome a fila, deduplica por `processed_event` e executa o carregamento.
- **Topologia:** declarada pelas duas aplicações, com os mesmos argumentos. A API declara também a fila para que um evento publicado antes da primeira subida do processador não seja descartado.
- **Banco:** compartilhado nesta etapa. A API é dona do esquema (Flyway); o processador não roda migrações. Os testes do processador aplicam as migrações da API a partir do repositório.

### Quem escreve em cada tabela

| Tabela | API | Processador |
|---|---|---|
| `purchase` | criação, `PAID`, `PAYMENT_DECLINED`, reprocessamento | `COMPLETED`, `LOADING_FAILED` |
| `loading` | criação, reprocessamento | tentativas e estado final |
| `loaded_product` | — | inserção |
| `processed_event` | consumidor `payment-callback` | consumidor `loading-processor` |
| `outbox_event`, `audit_entry` | sim | — |

As transições são sempre condicionadas ao estado anterior (`where status = ...`), então as duas aplicações não sobrescrevem o trabalho uma da outra.

## Alternativas consideradas

- **Kafka:** log particionado e retenção são úteis para reprocessar histórico e para volume alto. Para filas de trabalho com dead-letter e poucos consumidores, o RabbitMQ é mais simples de operar.
- **Solace:** relevante no mercado de transportes, mas sem imagem gratuita equivalente para desenvolvimento local e CI. A interface `EventPublisher` mantém a troca possível.
- **Banco separado por serviço:** isolamento total, mas exigiria duplicar dados de cartão e produto ou chamadas síncronas entre serviços. Fica para quando houver um motivo concreto (por exemplo, escala diferente de leitura).

## Consequências

- Compra e pagamento continuam funcionando com o broker ou o processador fora do ar (experimentos [001](../experimentos/001-broker-indisponivel.md) e [002](../experimentos/002-processador-indisponivel.md)).
- Mudanças de esquema precisam ser compatíveis com a versão anterior do processador durante o deploy.
- A topologia está em dois lugares; divergir os argumentos faz a aplicação falhar ao declarar a fila. Candidata a ir para um arquivo de definições do RabbitMQ quando houver Kubernetes.
