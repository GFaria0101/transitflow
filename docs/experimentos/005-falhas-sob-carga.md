# 005 - Quedas durante a carga: processador, broker e API

**Data:** 2026-12-19 · **Ambiente:** Windows 11, Docker 29.10.1 (WSL 2, 20 CPUs, 7.6 GB), Docker Compose do repositório, k6 2.4.0, relay e processador do experimento [004](004-carga.md) · **Carga:** 50 compras/s por 1 minuto

## Hipótese

Os experimentos [001](001-broker-indisponivel.md) e [002](002-processador-indisponivel.md) derrubaram o broker e o processador com poucas compras. Aqui as quedas acontecem com 50 compras/s. Espera-se que:

- **Processador fora:** as compras continuem sendo aceitas, as mensagens fiquem na fila e sejam processadas quando ele voltar.
- **Broker fora:** as compras continuem sendo aceitas, os eventos fiquem na outbox e sejam publicados quando ele voltar.
- **API fora:** as requisições falhem durante a queda, mas nenhuma compra aceita antes se perca, inclusive as que tinham evento ainda não publicado.

Em todos os casos: nenhum título duplicado, outbox e DLQ vazias no fim.

## Procedimento

```bash
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m --falha processador --falha-em 20 --falha-por 10
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m --falha broker      --falha-em 20 --falha-por 15
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m --falha api         --falha-em 20 --falha-por 5
```

Aos 20 s de carga, o serviço é encerrado com `docker compose kill` (SIGKILL, sem desligamento ordenado) e iniciado de novo depois do intervalo. As verificações no banco são as mesmas do experimento 004.

## Resultado

| queda | fora do ar | compras aceitas | requisições com erro | pagamento até título (p50 / p95 / máx) | outbox / DLQ |
|---|---|---|---|---|---|
| processador, 10 s | 21 → 35 s | 2968 de 2968 | 0 | 6,9 / 26,2 / 28,8 s | 0 / 0 |
| broker, 15 s | 21 → 37 s | 2981 de 2981 | 0 | 3,1 / 26,3 / 29,0 s | 0 / 0 |
| API, 5 s | 21 → 47 s | 1676 | 1274 de 4893 | 0,4 / 0,6 / 26,5 s | 0 / 0 |

- **Processador e broker:** a API não percebeu a queda. A latência da compra ficou dentro dos limites do k6 (p95 375 ms), e todas as compras viraram título com uma única tentativa. O atraso máximo, de cerca de 29 s, é o das compras pagas logo no início da queda: o tempo fora do ar mais o tempo para o processador ou o relay se reconectarem. O acúmulo foi esvaziado antes de a carga terminar (escoamento depois da carga: 0,8 s e 1,5 s).
- **API:** o processo ficou fora por 5 s, mas a API só voltou a responder 26 s depois do SIGKILL. Os 20 s a mais são a inicialização da JVM e do Spring com o agente do OpenTelemetry. Nesse período, 1274 requisições falharam com conexão recusada. Nenhuma compra aceita antes da queda se perdeu: os eventos gravados na outbox e ainda não publicados saíram quando a API voltou (o máximo de 26,5 s no atraso até o título).
- Nenhum título duplicado e todas as verificações passaram nas três quedas.

## Evidência

Saídas de `carga.py` (o JSON completo fica em `.resultados/`):

```text
carga                        50/s por 1m; falha: broker aos 20s por 15s
eventos                      21.1s rabbitmq encerrado com SIGKILL; 37.2s rabbitmq iniciado
compras criadas (k6/banco)   2981 / 2981
estados finais               COMPLETED 2981
títulos (duplicados)         2981 (0)
pagamento até título         p50 3070 ms, p95 26308 ms, p99 28273 ms, máx 28986 ms
outbox pendente / DLQ        0 / 0
```

```text
carga                        50/s por 1m; falha: api aos 20s por 5s
eventos                      21.0s api encerrada com SIGKILL; 26.7s api iniciada; 47.2s api respondendo
compras criadas (k6/banco)   1676 / 1676
requisições com erro         1274 de 4893
estados finais               COMPLETED 1676
pagamento até título         p50 363 ms, p95 551 ms, p99 3496 ms, máx 26501 ms
outbox pendente / DLQ        0 / 0
```

## Conclusão

Hipótese confirmada para as três quedas. A queda de processador ou broker só atrasa o título. A queda da API é a única que o passageiro vê, e é dominada pelo tempo de inicialização, não pelo tempo fora.

## Melhoria necessária

- **Mais de uma réplica da API** atrás do balanceador. O ambiente da Azure ([`apps.tf`](../../infra/azure/apps.tf)) usa `min_replicas = 1` para caber no orçamento de demonstração; com uma réplica, qualquer reinício deixa o sistema ~20 s sem vender. Duas réplicas já são seguras para a outbox: o relay trava o lote com `for update skip locked`, então cada evento é pego por um relay só.
- **Repetir automaticamente com a mesma `Idempotency-Key`** quando a conexão falhar. A repetição já é segura (experimento 004 e `PurchaseIdempotencyIT`) e o portal reaproveita a chave, mas só quando o passageiro clica de novo.
- Reduzir a inicialização da API (CDS/AOT da JVM) e medir de novo.
