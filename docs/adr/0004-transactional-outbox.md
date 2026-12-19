# 0004 - Transactional outbox para o evento de carregamento

**Estado:** Aceita

## Contexto

Quando o pagamento é confirmado, duas coisas precisam acontecer: gravar o novo estado no banco e avisar o processador de carregamentos. Gravar no banco e publicar no broker são operações em sistemas diferentes; sem cuidado, uma pode acontecer sem a outra:

- banco confirmado e publicação falha → compra paga que nunca é carregada (perda silenciosa);
- publicação feita e transação desfeita → carregamento de uma compra que não foi confirmada.

## Decisão

- Na mesma transação que confirma o pagamento, gravar o carregamento e uma linha em `outbox_event`.
- Um relay lê `outbox_event` ainda não publicados (`FOR UPDATE SKIP LOCKED`, em ordem de `id`), publica e marca `published_at`.
- A entrega é **pelo menos uma vez**. O consumidor registra `(consumer, event_id)` em `processed_event` e ignora repetições.
- O carregamento em si também é idempotente: `loaded_product.purchase_id` é único.

## Alternativas consideradas

- **Publicar direto depois do commit:** simples, mas perde o evento se a aplicação cair entre o commit e a publicação.
- **Transação distribuída (XA/2PC):** pouco suportada pelos brokers atuais e cara de operar.
- **CDC com Debezium:** lê o WAL do PostgreSQL e evita o polling. Mais robusto em volume alto, mas acrescenta Kafka Connect. Fica como alternativa documentada.

## Consequências

- Atraso entre a confirmação e o carregamento igual ao intervalo de polling (500 ms por padrão).
- A tabela cresce; será preciso uma rotina de limpeza para eventos publicados antigos.
- Métrica a acompanhar na fase 9: idade do evento mais antigo não publicado.
- Com o RabbitMQ (ADR 0006), o evento só é marcado como publicado depois da confirmação do broker. Na primeira falha o relay interrompe o lote, mantendo a ordem dos eventos pendentes, e passa a esperar cada vez mais entre as tentativas (1 s até 10 s). Medido no [experimento 001](../experimentos/001-broker-indisponivel.md).
- Revisado na fase 11 ([experimento 004](../experimentos/004-carga.md)): esperar a confirmação de cada evento antes de enviar o próximo limitava o relay a ~60 eventos/s, e a 100 compras/s o título saía 40 s depois do pagamento. Agora o lote inteiro é enviado e as confirmações são esperadas em seguida, na ordem. Um evento só é marcado depois do próprio ack. Se o lote vem cheio, o mesmo ciclo busca o próximo (até 20 lotes). Quando um evento do meio do lote falha, os seguintes podem já ter chegado ao broker sem ser marcados: serão enviados de novo e descartados pelo consumidor, o que a entrega "pelo menos uma vez" já admite.
