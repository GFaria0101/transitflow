# 002 - Processador indisponível

**Data:** 2026-12-15 · **Ambiente:** Windows 11, Docker 29.10.1, Docker Compose do repositório (PostgreSQL 17, RabbitMQ 4.4.2) · **Carga:** 3 compras

## Hipótese

Com o `loading-processor` parado, as compras confirmadas ficam como mensagens na fila `loading.requested` (durável, quorum). Quando o processador volta, todas são carregadas uma única vez.

## Procedimento

```bash
docker compose stop loading-processor
for i in 1 2 3; do python scripts/demo.py --no-wait; done
docker compose exec -T rabbitmq rabbitmqctl -q list_queues name messages_ready messages_unacknowledged consumers
docker compose start loading-processor
# acompanhar as 3 compras até COMPLETED
```

## Resultado

| Instante (UTC) | Evento |
|---|---|
| 10:37:35 | Processador parado |
| logo depois | 3 compras confirmadas: `PAID`, carregamento `PENDING`, eventos publicados |
| 5 s depois | Fila com 3 mensagens prontas e 0 consumidores |
| 10:38:15 | Processador iniciado |
| 10:38:20 | 3 compras `COMPLETED` (5 s após iniciar o contêiner, incluindo a subida da JVM) |

Cada compra terminou com 1 tentativa e 1 título. O tempo na fila variou de 9,7 s a 31,3 s, conforme o momento da compra.

## Evidência

```text
name                   messages_ready  messages_unacknowledged  consumers
loading.requested      3               0                        0
loading.requested.dlq  0               0                        0

  status   | attempts | titulos | espera_na_fila
-----------+----------+---------+-----------------
 COMPLETED |        1 |       1 | 00:00:09.747869
 COMPLETED |        1 |       1 | 00:00:31.284308
 COMPLETED |        1 |       1 | 00:00:20.773997
```

## Observação

Logo depois da conclusão, `rabbitmqctl list_queues` ainda mostrava 3 mensagens e 0 consumidores; alguns segundos depois mostrou 0 e 1. As estatísticas das filas quorum são atualizadas periodicamente. Um alerta de fila parada precisa olhar uma janela de tempo, não uma leitura isolada.

## Conclusão

Hipótese confirmada. A separação do processador (ADR 0006) permite parar ou atualizar o carregamento sem afetar as vendas.

## Melhoria necessária

- Métricas da fila (mensagens prontas e idade da mais antiga) no Prometheus, fase 9.
- Indicador de negócio "compras `PAID` há mais de N minutos", que detecta o problema mesmo sem olhar o broker.
