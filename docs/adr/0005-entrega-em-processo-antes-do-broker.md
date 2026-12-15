# 0005 - Entrega em processo antes do broker

**Estado:** Substituída por [0006](0006-rabbitmq-e-processador-separado.md)

## Contexto

O primeiro marco pede uma compra completa funcionando localmente. O broker está planejado para a fase 5. Esperar por ele atrasaria a validação da outbox, da idempotência do consumidor e das novas tentativas.

## Decisão

- O relay da outbox chama uma interface `EventPublisher`.
- A implementação atual, `InProcessEventPublisher`, entrega o evento ao handler do módulo `loading` dentro da mesma aplicação, numa transação própria (`REQUIRES_NEW`).
- Novas tentativas de carregamento são agendadas no banco (`next_attempt_at`) e executadas por um agendador que usa `SKIP LOCKED`.

## Consequências

- O handler já trata entregas repetidas como se viessem de um broker.
- Na fase 5, `EventPublisher` ganha uma implementação RabbitMQ e o handler passa a ser um listener em `apps/loading-processor`. A lógica de carregamento não muda.
- Enquanto isso, a API e o processador falham juntos; o cenário "processador indisponível" só pode ser testado depois da separação.
