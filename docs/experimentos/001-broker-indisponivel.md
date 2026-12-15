# 001 - Broker indisponível

**Data:** 2026-12-15 · **Ambiente:** Windows 11, Docker 29.10.1, Docker Compose do repositório (PostgreSQL 17, RabbitMQ 4.4.2, API e processador em Java 25) · **Carga:** 1 compra

## Hipótese

Com o RabbitMQ parado, a API continua aceitando compras e confirmações de pagamento. O evento `LoadingRequested` fica pendente na outbox e é publicado quando o broker volta, sem perda e sem carregamento duplicado.

## Procedimento

```bash
docker compose up -d --build --wait
docker compose stop rabbitmq
python scripts/demo.py --no-wait            # compra + confirmação do pagamento
curl -i http://localhost:8080/actuator/health/readiness
# ~20 s depois
docker compose exec -T postgres psql -U transitflow -c \
  "select p.status, l.status, o.published_at is not null, o.publish_attempts, o.last_error
   from purchase p join loading l on l.purchase_id = p.id join outbox_event o on o.aggregate_id = l.id
   where p.id = '<id da compra>'"
docker compose start rabbitmq
# acompanhar GET /api/v1/purchases/<id> até COMPLETED
```

## Resultado

| Instante (UTC) | Evento |
|---|---|
| 10:36:41 | RabbitMQ parado |
| logo depois | Compra criada (`201`) e pagamento confirmado (`APPLIED`). Readiness da API: `200` |
| ~20 s depois | Compra `PAID`, carregamento `PENDING`, evento não publicado, 25 tentativas de publicação |
| 10:37:14 | RabbitMQ iniciado |
| 10:37:23 | Compra `COMPLETED` (cerca de 9 s após iniciar o broker, incluindo a subida dele) |

Estado final: 1 carregamento com 1 tentativa, 1 título no cartão, evento publicado 28,5 s depois de criado, após 41 tentativas de publicação.

## Evidência

```text
 compra | carregamento | publicado | publish_attempts | last_error
--------+--------------+-----------+------------------+-------------------------------------------------
 PAID   | PENDING      | f         |               25 | org.springframework.amqp.AmqpIOException: java.net.UnknownHostException: rabbitmq

  compra   | carregamento | attempts | publish_attempts | atraso_publicacao | titulos
-----------+--------------+----------+------------------+-------------------+---------
 COMPLETED | COMPLETED    |        1 |               41 | 00:00:28.474237   |       1
```

```text
WARN ... OutboxRelay : Falha ao publicar evento id=2 type=LoadingRequested eventId=6cc2e0ef-... pendentes_no_lote=1: java.net.UnknownHostException: rabbitmq
```

## Conclusão

Hipótese confirmada. A compra não depende do broker para ser aceita, e nenhum evento se perdeu: o relay só marca o evento depois da confirmação do RabbitMQ (publisher confirms). O grupo de readiness da API não inclui o RabbitMQ de propósito, para que um orquestrador não tire a API do ar por causa do broker.

## Melhorias aplicadas

1. **Espera crescente no relay da outbox.** Depois de falhas seguidas, o relay espera 1 s, 2 s, 4 s, 8 s e depois 10 s entre as tentativas (`transitflow.outbox.retry-base-delay` e `retry-max-delay`). O teto também é o atraso máximo para retomar a publicação depois que o broker volta, por isso ficou em 10 s e não mais. Um sucesso zera a espera e registra `Publicação retomada depois de N falhas consecutivas`. Coberto por `PublishBackoffTest` e `OutboxBrokerOutageIT`.
2. **Timeout de conexão com o RabbitMQ em 5 s** nas duas aplicações. Ao repetir o experimento, o consumidor do processador ficou preso 60 s numa única tentativa de reconexão (`SocketTimeoutException: Connect timed out`, timeout padrão do cliente) e a compra só concluiu 23 s depois de o broker voltar. Na primeira execução isso não apareceu por acaso de timing.

## Repetição depois das melhorias

**Data:** 2026-12-15 · mesmo ambiente e procedimento · broker parado por 37 s (11:21:17 a 11:21:54 UTC)

| | Antes | Depois |
|---|---|---|
| `WARN` de publicação no log da API | 40 | 5 |
| Tentativas de publicação do evento | 41 | 6 |
| Conclusão da compra após iniciar o broker | 9 s na 1ª execução, 23 s na 2ª | 8 s |
| Do evento publicado ao título carregado | — | 56 ms |
| Títulos no cartão | 1 | 1 |

```text
11:21:33.570Z falhas_consecutivas=1 próxima_tentativa_em=PT1S
11:21:34.576Z falhas_consecutivas=2 próxima_tentativa_em=PT2S
11:21:36.583Z falhas_consecutivas=3 próxima_tentativa_em=PT4S
11:21:40.591Z falhas_consecutivas=4 próxima_tentativa_em=PT8S
11:21:52.594Z falhas_consecutivas=5 próxima_tentativa_em=PT10S
11:22:02.667Z Publicação retomada depois de 5 falhas consecutivas
11:22:02.737Z Carregamento concluído loadingId=b45f346d-...   (loading-processor)
```

```text
  compra   | attempts | publish_attempts | atraso_publicacao | publicado_ate_carregado | titulos
-----------+----------+------------------+-------------------+-------------------------+---------
 COMPLETED |        1 |                6 | 00:00:33.534658   | 00:00:00.05638          |       1
```

## Melhoria necessária

- Expor a idade do evento pendente mais antigo como métrica (fase 9), com alerta.
- A espera fica em memória, por instância. Com várias instâncias da API, cada uma desacelera sozinha; aceitável enquanto forem poucas.
