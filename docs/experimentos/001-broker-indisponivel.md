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

## Melhoria necessária

- O relay tenta de novo a cada 500 ms e gera um `WARN` por tentativa (40 linhas em ~20 s). Adicionar espera crescente entre tentativas depois de falhas consecutivas.
- Expor a idade do evento pendente mais antigo como métrica (fase 9), com alerta.
