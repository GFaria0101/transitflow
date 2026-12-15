# 003 - Mensagem que falha repetidamente vai para a DLQ

**Data:** 2026-12-15 · **Ambiente:** Windows 11, Docker 29.10.1, Docker Compose do repositório (RabbitMQ 4.4.2) · **Carga:** 1 mensagem

## Hipótese

Uma mensagem que o processador não consegue tratar (aqui, um `loadingId` que não existe) é tentada 3 vezes e depois rejeitada sem reenfileirar, indo para `loading.requested.dlq`. A fila principal não fica bloqueada e nada é gravado no banco.

## Procedimento

Publicar direto no exchange pelo painel HTTP do RabbitMQ, imitando um produtor com defeito:

```bash
curl -u transitflow:transitflow -H "content-type: application/json" \
  -X POST http://localhost:15672/api/exchanges/%2F/transitflow.events/publish \
  -d '{"properties":{"message_id":"<uuid>","type":"LoadingRequested","content_type":"application/json"},
       "routing_key":"LoadingRequested",
       "payload":"{\"loadingId\":\"<uuid inexistente>\",\"purchaseId\":\"<uuid>\"}",
       "payload_encoding":"string"}'
docker compose exec -T rabbitmq rabbitmqctl -q list_queues name messages_ready consumers
```

## Resultado

- Mensagem roteada (`{"routed":true}`).
- O listener falhou com `IllegalStateException: Carregamento inexistente`, 3 tentativas, e o `RejectAndDontRequeueRecoverer` rejeitou a mensagem cerca de 4 s depois da publicação.
- `loading.requested`: 0 mensagens. `loading.requested.dlq`: 1 mensagem.
- `processed_event` sem registro para o `message_id`: a transação foi desfeita, então a mensagem pode ser reenviada depois de corrigida.

## Evidência

```text
WARN ... RejectAndDontRequeueRecoverer : Retries exhausted for message ... messageId=6c76063e-aa63-4b83-95a5-3c6ce7550331, type=LoadingRequested
Caused by: java.lang.IllegalStateException: Carregamento inexistente: 787418fa-fa76-4448-9222-46a573f2ebe8
```

Mensagem lida na DLQ:

```text
message_id            6c76063e-aa63-4b83-95a5-3c6ce7550331
x-first-death-reason  rejected
x-first-death-queue   loading.requested
payload               {"loadingId":"787418fa-...","purchaseId":"787418fa-..."}
```

## Conclusão

Hipótese confirmada. Coberto também por testes automatizados (`LoadingConsumerIT`: JSON inválido e carregamento inexistente).

## Melhoria necessária

- Endpoint ou script de suporte para listar a DLQ e reenviar mensagens, com registro na auditoria.
- Alerta quando a DLQ tiver qualquer mensagem.
