# TransitFlow

**Plataforma fictícia de bilhética digital: compras e carregamentos assíncronos, com idempotência, outbox transacional e recuperação de falhas.**

[![ci](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml/badge.svg)](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml)

Uma empresa de transportes (fictícia) vende passes mensais e viagens avulsas que são carregados em cartões virtuais. **Pagamento confirmado e carregamento concluído são estados separados**: o pagamento pode ser confirmado duas vezes, chegar fora de ordem ou ser seguido por uma falha no sistema de cartões. O projeto mostra como tratar esses casos sem cobrar ou carregar em dobro, e como o suporte investiga e recupera o que falhou.

Todos os dados, empresas, preços e regras são fictícios.

```mermaid
flowchart LR
  P[Passageiro] -->|POST /purchases<br/>Idempotency-Key| API[API Spring Boot]
  SIM[Simulador de pagamentos] -->|callback| API
  API --> DB[(PostgreSQL)]
  DB -->|outbox_event| RELAY[Relay da outbox]
  RELAY -->|LoadingRequested| PROC[Processador de carregamentos]
  PROC -->|novas tentativas| PROC
  PROC --> DB
  SUP[Suporte] -->|reprocessa com auditoria| API
```

## O que já funciona

| Garantia | Como | Teste |
|---|---|---|
| Compra repetida não duplica | `Idempotency-Key` única + `INSERT ... ON CONFLICT DO NOTHING`; 20 requisições simultâneas geram uma compra | `PurchaseIdempotencyIT` |
| Confirmação duplicada tem um único efeito | `processed_event` por `eventId` + transição condicionada a `PENDING` | `PaymentCallbackIT` |
| Recusa fora de ordem não desfaz a confirmação | O primeiro resultado final vence | `PaymentCallbackIT` |
| Confirmação e evento nunca se separam | Transactional outbox na mesma transação ([ADR 0004](docs/adr/0004-transactional-outbox.md)) | `OutboxRedeliveryIT` |
| Reentrega do evento não carrega duas vezes | Consumidor idempotente + `loaded_product.purchase_id` único | `OutboxRedeliveryIT` |
| Falhas temporárias são retentadas | Backoff exponencial com limite, `FOR UPDATE SKIP LOCKED` | `LoadingRetryIT` |
| Falhas esgotadas vão para o suporte | Estado `FAILED`, reprocessamento com motivo e auditoria | `LoadingRetryIT` |
| Dinheiro sem ponto flutuante | `NUMERIC(10,2)`, `BigDecimal`, JSON como string decimal | `PurchaseIdempotencyIT` |

Os testes de integração rodam contra PostgreSQL real com Testcontainers.

## Executar

**Requisitos:** Docker e Python 3 (só para o script de demonstração). Java 25 é necessário apenas para rodar os testes fora do Docker.

```bash
docker compose up -d --build
python scripts/demo.py --duplicate-callback
```

Saída resumida:

```text
== Compra enviada duas vezes com a mesma Idempotency-Key
1ª: HTTP 201 compra 32e259b4-... PENDING_PAYMENT 40.00 EUR
2ª: HTTP 200 compra 32e259b4-... Idempotent-Replayed=true

== Simulador de pagamentos: CONFIRMED
callback 1: HTTP 200 {'outcome': 'APPLIED', 'paymentStatus': 'CONFIRMED'}
callback 2: HTTP 200 {'outcome': 'DUPLICATE', 'paymentStatus': 'CONFIRMED'}

== Acompanhando a compra
compra=COMPLETED carregamento=COMPLETED tentativas=1
```

Para ver as novas tentativas, suba a API com falhas simuladas no sistema de cartões:

```bash
CARD_SYSTEM_FAILURE_RATE=0.6 docker compose up -d --build api
python scripts/demo.py --product SINGLE_TRIP
```

```text
compra=PAID carregamento=RETRY_SCHEDULED tentativas=1 erro=Sistema de cartões indisponível (falha simulada)
compra=PAID carregamento=RETRY_SCHEDULED tentativas=2 erro=Sistema de cartões indisponível (falha simulada)
compra=COMPLETED carregamento=COMPLETED tentativas=3
```

Remover o ambiente, incluindo o volume do banco:

```bash
docker compose down -v
```

### Testes

```bash
cd apps/api
./mvnw verify
```

## Stack

| Em uso | Próximas fases |
|---|---|
| Java 25, Spring Boot 4, `JdbcClient` | RabbitMQ (fila de falhas) |
| PostgreSQL 17, Flyway | Keycloak, React + TypeScript |
| Testcontainers, JUnit 5, Awaitility | GitLab CI, Terraform + Azure |
| Docker Compose, GitHub Actions | Kubernetes + Helm, OpenTelemetry, Prometheus, Grafana |

Cada tecnologia nova entra com um problema que ela resolve. Detalhes em [roadmap](docs/roadmap.md).

## Documentação

- [Produto](docs/produto.md): problema, usuários, limites e cenários
- [Regras de negócio](docs/regras-de-negocio.md): estados, idempotência, eventos repetidos e fora de ordem
- [Arquitetura](docs/arquitetura.md): componentes, fluxo da compra e modelo de dados
- [API](docs/api.md)
- [Decisões de arquitetura](docs/adr/)
- [Experimentos de falha](docs/experimentos/)
- [Roadmap](docs/roadmap.md)

## Estrutura

```text
apps/api/        API principal (monólito modular)
docs/            produto, regras, arquitetura, ADRs, experimentos
scripts/         demonstração e simulação do provedor de pagamentos
docker-compose.yml
```

## Limitações conhecidas

- Sem autenticação: até a fase 6, o ator do suporte vem de um cabeçalho e qualquer cliente pode consultar qualquer cartão.
- O evento de carregamento é entregue dentro do processo; API e processador falham juntos até a fase 5 ([ADR 0005](docs/adr/0005-entrega-em-processo-antes-do-broker.md)).
- As tabelas `outbox_event` e `processed_event` ainda não têm rotina de limpeza.
- Ainda não há métricas nem rastreamento distribuído.
