# 004 - Compras simultâneas: capacidade e gargalo da outbox

**Data:** 2026-12-19 · **Ambiente:** Windows 11, Docker 29.10.1 (WSL 2, 20 CPUs, 7.6 GB), Docker Compose do repositório, k6 2.4.0 na mesma máquina · **Carga:** taxa de chegada constante de 50, 100 e 150 compras/s por 1 minuto

## Hipótese

A API aceita 100 compras/s com p95 abaixo de 500 ms. Cada compra paga vira título em menos de 2 s (p95). Sob carga continuam valendo as garantias dos testes: nenhuma compra perdida, nenhum título duplicado, nenhum pagamento confirmado sem título.

## Procedimento

```bash
docker compose up -d --build --wait
python scripts/confiabilidade/carga.py --taxa 100 --duracao 1m
```

[`compra.js`](../../scripts/confiabilidade/compra.js) (k6) emite cartões para dois passageiros e obtém os tokens uma vez. Depois, a cada iteração:

1. Compra com uma `Idempotency-Key` nova. Em 10% das compras, repete o pedido com a mesma chave e espera a mesma compra (`Idempotent-Replayed`).
2. Envia o callback de pagamento `CONFIRMED`. Em 5% dos casos, envia o mesmo callback de novo e espera `DUPLICATE`.

[`carga.py`](../../scripts/confiabilidade/carga.py) roda o k6 e amostra a CPU de cada contêiner a cada 5 s. Depois espera todas as compras chegarem a um estado final e confere no banco:

- compras do k6 = compras no banco;
- concluídas = pagamentos confirmados = títulos, sem duplicados;
- outbox pendente 0 e DLQ 0.

"Pagamento até título" é `loading.completed_at - payment.updated_at`. O resultado de cada rodada fica em `.resultados/<data>-carga.json`.

Para comparar configurações, cada uma foi medida com o ambiente recriado do zero (`docker compose down -v`). A configuração do processador foi variada com `SPRING_RABBITMQ_LISTENER_SIMPLE_CONCURRENCY`.

## Resultado

### Antes: o relay da outbox limitava a ~60 eventos/s

Com a versão 0.10.0, a 50 compras/s tudo ficou dentro do esperado. A partir de 100/s, o atraso entre pagamento e título cresceu durante toda a carga:

| 0.10.0 | 50/s | 100/s | 150/s |
|---|---|---|---|
| compras concluídas | 3001 de 3001 | 5912 de 5912 | 8615 de 8615 |
| latência da compra (mediana / p95) | 8 / 85 ms | 7 / 1031 ms | 8 / 866 ms |
| pagamento até título (p50 / p95) | 0,6 / 2,3 s | 24 / 41 s | 56 / 88 s |
| acúmulo depois da carga | 1,9 s | 41 s | 91 s |

Separando o tempo por etapa (100/s), a espera estava toda antes do broker:

| etapa | p50 | p95 |
|---|---|---|
| outbox: gravado → publicado | 25 214 ms | 39 757 ms |
| processador: publicado → concluído | 1 ms | 16 ms |

O relay buscava 50 eventos a cada 500 ms e esperava a confirmação do broker de cada evento antes de enviar o próximo: cerca de 60 eventos/s. Acima disso a outbox só crescia. Nenhuma garantia foi violada; as compras apenas demoravam.

### Mudanças

1. **Confirmações em paralelo:** o relay envia o lote inteiro e só depois espera os acks, na ordem. Um evento só é marcado como publicado depois do próprio ack. Na primeira falha, o lote para e o backoff do experimento 001 continua valendo.
2. **Esvaziar o acúmulo no mesmo ciclo:** se o lote veio cheio, o relay busca o próximo sem esperar o intervalo, até 20 lotes por ciclo. Coberto por `OutboxDrainIT`.
3. **2 consumidores no processador:** com o relay mais rápido, a fila do processador passou a acumular a partir de 150/s.

### Depois

Configurações comparadas com o relay novo (p95 de pagamento até título; ✓ = limites do k6 respeitados):

| processador | 50/s | 100/s | 150/s |
|---|---|---|---|
| 1 consumidor | 0,7 s ✓ | 1,7 s ✓ | 3,7 s, compra p95 828 ms |
| **2 consumidores** | **0,6 s ✓** | **0,8 s ✓** | 5,3 s, compra p95 2,2 s |
| 4 consumidores | 0,7 s ✓ | 1,0 s, compra p95 1,7 s | 3,4 s, compra p95 4,2 s |

Com 4 consumidores, o processador disputa o PostgreSQL com a API e a latência da compra piora. Por isso ficaram 2. O acúmulo depois da carga caiu de 41 s para menos de 1 s a 100/s, e de 91 s para menos de 1 s a 150/s.

Repetindo 100/s três vezes com a configuração final:

| repetição | compras | compra (mediana / p95) | pagamento até título (p50 / p95) |
|---|---|---|---|
| 1 | 5795 | 12 / 812 ms | 0,5 / 3,4 s |
| 2 | 5907 | 7 / 611 ms | 0,4 / 1,6 s |
| 3 | 5824 | 7 / 1475 ms | 0,4 / 2,9 s |

Em todas as rodadas (antes e depois) as verificações passaram: compras do k6 = compras no banco, todos os pagamentos confirmados com exatamente um título, outbox vazia e DLQ vazia.

## Conclusão

- **Capacidade sustentada neste ambiente: 50 compras/s** dentro dos limites (compra p95 < 500 ms, título p95 < 1 s), estável entre rodadas.
- **100 compras/s está no limite.** A mediana se mantém em ~7 ms e os títulos saem em ~0,4 s, mas o p95 da compra varia de 84 ms a 1,5 s entre rodadas idênticas. Nessa faixa, a API (1–2 núcleos), o PostgreSQL e o RabbitMQ disputam a mesma máquina que gera a carga e roda o Keycloak. O pool de conexões não teve espera (`hikaricp_connections_pending` 0) e a maior pausa de GC foi de 286 ms.
- **150 compras/s ultrapassa os limites** em todas as configurações, mas continua correto: nenhuma compra perdida ou duplicada.
- A hipótese de 100/s com p95 < 500 ms **não se confirmou** neste ambiente. A de que o sistema continua correto sob carga se confirmou.

Estes números valem para uma máquina de desenvolvimento com tudo compartilhado, não para produção.

## Evidência

- Testes: `OutboxDrainIT` (acúmulo de 25 eventos com lote de 10 publicado num único `poll()`) e `OutboxBrokerOutageIT` (falha do broker com o envio assíncrono).
- Consulta usada para separar as etapas:

```sql
select percentile_cont(0.5) within group (order by o.published_at - o.created_at),
       percentile_cont(0.5) within group (order by l.completed_at - o.published_at)
from outbox_event o join loading l on l.id = o.aggregate_id
where o.created_at >= now() - interval '75 seconds';
```

- Saída de uma rodada (100/s, configuração final):

```text
compras criadas (k6/banco)   5907 / 5907
estados finais               COMPLETED 5907
títulos (duplicados)         5907 (0)
latência da compra           med 7.1 ms, p95 611.2 ms, p99 1236.1 ms, máx 2359.2 ms
pagamento até título         p50 399 ms, p95 1561 ms, p99 2818 ms, máx 3391 ms
outbox pendente / DLQ        0 / 0
```

## Melhoria necessária

- Medir num ambiente com recursos separados para gerador de carga, aplicação e banco (por exemplo, o ambiente da Azure da [fase 10](../azure.md)) antes de tratar qualquer número como capacidade.
- Métrica e alerta de idade do evento mais antigo da outbox. Neste experimento o atraso de 40 s só apareceu na consulta SQL.
