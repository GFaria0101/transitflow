# TransitFlow

**English** · [Português (Brasil)](README.pt-BR.md)

**A fictional digital ticketing platform: asynchronous purchases and card loadings, with idempotency, a transactional outbox, RabbitMQ, Keycloak, failure recovery and end-to-end observability.**

[![ci](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml/badge.svg)](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml)
[![release](https://img.shields.io/github/v/release/GFaria0101/transitflow)](https://github.com/GFaria0101/transitflow/releases)

A (fictional) transit operator sells monthly passes and single trips that are loaded onto virtual cards. **A confirmed payment and a completed loading are separate states**: a payment can be confirmed twice, arrive out of order or be followed by a failure in the card system, and the broker or the processor can go down. The project shows how to handle these cases without charging or loading twice, and how support investigates and recovers what failed.

All data, companies, prices and rules are fictional. The application, its messages and the detailed documentation under [docs/](docs/) are in Portuguese.

```mermaid
flowchart LR
  P[Passenger] --> PORTAL[React portal]
  SUP[Support] -->|audited reprocessing| PORTAL
  PORTAL -.->|PKCE login| KC[Keycloak]
  PORTAL -->|Bearer + Idempotency-Key| API[API]
  PORTAL -->|pays| SIM[Payment simulator]
  SIM -->|callback| API
  API --> DB[(PostgreSQL)]
  API -->|outbox + publisher confirms| MQ{{RabbitMQ}}
  MQ -->|loading.requested| PROC[loading-processor]
  MQ -.->|technical failures| DLQ[(DLQ)]
  PROC -->|retries| PROC
  PROC --> DB
```

## What works today

| Guarantee | How | Evidence |
|---|---|---|
| A repeated purchase is not duplicated | Unique `Idempotency-Key` + `INSERT ... ON CONFLICT DO NOTHING`; 20 concurrent requests create one purchase | `PurchaseIdempotencyIT` |
| A duplicate confirmation has a single effect | `processed_event` by `eventId` + transition conditioned on `PENDING` | `PaymentCallbackIT` |
| An out-of-order decline does not undo a confirmation | The first final result wins | `PaymentCallbackIT` |
| Confirmation and event never diverge | Transactional outbox in the same transaction ([ADR 0004](docs/adr/0004-transactional-outbox.md)) | `OutboxPublishIT` |
| A broker outage does not lose events | An event leaves the outbox only after the RabbitMQ ack; increasing wait between attempts | [Experiment 001](docs/experimentos/001-broker-indisponivel.md) |
| A processor outage does not affect sales | Durable queue; loading resumes when it comes back | [Experiment 002](docs/experimentos/002-processador-indisponivel.md) |
| Redelivery does not load twice | Idempotent consumer + unique `loaded_product.purchase_id` | `LoadingConsumerIT` |
| Temporary failures are retried | Capped exponential backoff, `FOR UPDATE SKIP LOCKED` | `LoadingConsumerIT` |
| Exhausted failures go to support | `FAILED` state, reprocessing with a reason and an audit trail | `LoadingConsumerIT`, `SupportReprocessIT` |
| An invalid message does not block the queue | 3 attempts and a dead-letter queue ([ADR 0007](docs/adr/0007-falha-de-negocio-x-falha-tecnica.md)) | `LoadingConsumerIT`, [experiment 003](docs/experimentos/003-mensagem-invalida-dlq.md) |
| Concurrent purchases without loss or duplicates | Outbox relay with batched confirms; processor with 2 consumers. 50 purchases/s within limits on this machine, product loaded in ~0.4 s | [Experiment 004](docs/experimentos/004-carga.md) (k6) |
| Outages under load do not lose purchases | Processor, broker and API taken down at 50 purchases/s; no product loaded twice | [Experiment 005](docs/experimentos/005-falhas-sob-carga.md) |
| A release can be rolled back without restoring the database | Migrations only add; the previous version publishes events written by the new one | [Experiment 006](docs/experimentos/006-rollback-de-versao.md) |
| The database can be recovered from a backup | `pg_dump`/`pg_restore` checked table by table; RTO and RPO measured | [Experiment 007](docs/experimentos/007-backup-e-restauracao.md) |
| Passengers only see their own data | Keycloak JWT validated (issuer, audience, expiry), role per route and resource ownership; another user's resource returns `404` ([ADR 0008](docs/adr/0008-keycloak-e-autorizacao.md)) | `AuthorizationIT`, end-to-end test |
| Each actor only plays its own role | `passenger`, `support`, `admin` and `payment-provider` roles; the audit actor comes from the token | `AuthorizationIT`, `SupportReprocessIT`, `ProductAdminIT` |
| Retrying a purchase after a network failure does not charge twice | The portal creates the `Idempotency-Key` on the first attempt and reuses it | `BuyPage.test.tsx` |
| Full flow in the browser | Keycloak login, purchase, payment on the provider page and tracking ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)) | Playwright in CI |
| The cloud environment is reproducible and disposable | Terraform creates the network, a private database and Container Apps with the published images; per-environment generated secrets; validation on every commit and an end-to-end purchase after `apply` ([ADR 0012](docs/adr/0012-azure-container-apps-com-terraform.md)) | `terraform test` (mocked provider) in CI; not yet applied to a subscription |
| A purchase can be traced across every component | One trace spans the API, outbox, RabbitMQ and processor; spans and logs carry the purchase id ([ADR 0011](docs/adr/0011-observabilidade.md)) | `trace_purchase.py` in CI |
| What is released is what was tested | Images built once per commit, tested end to end as published and promoted by digest; the release starts on a clean machine without the source code ([ADR 0010](docs/adr/0010-entrega-com-imagens-promovidas.md)) | `ci` and `release` workflows |
| Money without floating point | `NUMERIC(10,2)`, `BigDecimal`, JSON as a decimal string | `PurchaseIdempotencyIT` |

Integration tests run against real PostgreSQL and RabbitMQ with Testcontainers. CI also starts the full environment with Docker Compose and runs the purchase flow end to end, in the browser (Playwright) and with the demo script.

## Run

**Requirements:** Docker. Python 3 only for the demo script; Java 25 and Node 24 only to run the tests outside Docker.

With the images of a published release (nothing is compiled):

```bash
TRANSITFLOW_VERSION=0.11.0 docker compose up -d --no-build --wait
```

Or from source:

```bash
docker compose up -d --build --wait
```

On Azure, with Terraform: [docs/azure.md](docs/azure.md) shows how to create the environment in your subscription, make a purchase and remove everything.

Open http://localhost:5173, click **Entrar** and sign in with one of the development users ([infra/keycloak](infra/keycloak/README.md)): `ana` or `bruno` (passengers) and `carla` (support). Issue a card, buy a product, confirm or decline it on the simulated provider page and follow the loading.

![Purchase completed in the portal](docs/img/portal-compra.png)

The same flow from the command line, with a repeated callback:

```bash
python scripts/demo.py --duplicate-callback
```

Abridged output (passenger `ana` buys; the simulator confirms with its own token):

```text
== Login de ana e emissão de cartão
ana: cartão TF1000000002 (e33f0ddf-...)

== Compra enviada duas vezes com a mesma Idempotency-Key
1ª: HTTP 201 compra c828ec98-... PENDING_PAYMENT 40.00 EUR
2ª: HTTP 200 compra c828ec98-... Idempotent-Replayed=true

== Simulador de pagamentos: CONFIRMED
callback 1: HTTP 200 {'outcome': 'APPLIED', 'paymentStatus': 'CONFIRMED'}
callback 2: HTTP 200 {'outcome': 'DUPLICATE', 'paymentStatus': 'CONFIRMED'}

== Acompanhando a compra
compra=COMPLETED carregamento=COMPLETED tentativas=1

== Autorização
bruno consulta o cartão de ana: HTTP 404
sem token: HTTP 401
```

To see retries, start the processor with simulated card system failures. Here the first 2 attempts of each loading fail; `CARD_SYSTEM_FAILURE_RATE=0.6` makes failures random instead, and then a loading may exhaust its 5 attempts:

```bash
CARD_SYSTEM_FAILURES_PER_LOADING=2 docker compose up -d --wait loading-processor
python scripts/demo.py --product SINGLE_TRIP
```

```text
compra=PAID carregamento=RETRY_SCHEDULED tentativas=1 erro=Sistema de cartões indisponível (falha simulada)
compra=PAID carregamento=RETRY_SCHEDULED tentativas=2 erro=Sistema de cartões indisponível (falha simulada)
compra=COMPLETED carregamento=COMPLETED tentativas=3
```

| Service | Address |
|---|---|
| Portal | http://localhost:5173 |
| API | http://localhost:8080 |
| loading-processor (health) | http://localhost:8081/actuator/health |
| RabbitMQ management | http://localhost:15672 (`transitflow` / `transitflow`) |
| Keycloak | http://localhost:8180 (development users in [infra/keycloak](infra/keycloak/README.md)) |
| Payment simulator | http://localhost:8090 |
| Grafana (*Operação* and *Investigar uma compra* dashboards) | http://localhost:3000 |
| Jaeger (traces) | http://localhost:16686 |
| Prometheus (metrics and alerts) | http://localhost:9090 |

### Investigate a purchase

The demo script prints the purchase id at the end (`compra: <id>`). With it:

```bash
python scripts/trace_purchase.py <id>
```

```text
Compra 76b824d5-...: 7 trace(s), 50 span(s), 7 log(s)

16:29:41.214  transitflow-api                trace 1  span POST /api/v1/purchases (34.6 ms)
16:29:41.239  transitflow-api                trace 1  log  INFO  Compra criada purchaseId=76b824d5-... produto=SINGLE_TRIP
16:29:47.461  transitflow-api                trace 3  span POST /api/v1/payment-provider/callbacks (20.2 ms)
16:29:47.475  transitflow-api                trace 3  log  INFO  Pagamento confirmado purchaseId=76b824d5-... loadingId=bb730b20-...
16:29:47.821  transitflow-api                trace 3  span outbox publish LoadingRequested (15.3 ms)
16:29:47.840  transitflow-loading-processor  trace 3  span LoadingRequested process (90.1 ms)
16:29:47.860  transitflow-loading-processor  trace 3  span card-system load (43.1 ms) ERRO
16:29:47.921  transitflow-loading-processor  trace 3  log  WARN  Falha temporária no carregamento loadingId=bb730b20-... tentativa=1
16:29:50.040  transitflow-loading-processor  trace 4  span loading retry (17.5 ms)
...
16:30:18.194  transitflow-loading-processor  trace 7  log  ERROR Carregamento falhou ... tentativas=5 erro=RETRIES_EXHAUSTED: Sistema de cartões indisponível (falha simulada)
```

The purchase, the confirmation, the outbox publication and the first processor attempt share the same trace (3), even though publication happens on another thread. Each scheduled retry is a trace of its own, found by the same id.

The same in Grafana, on the *Investigar uma compra* dashboard: API and processor logs and the traces of each, linked to Jaeger.

![Investigating a purchase in Grafana](docs/img/grafana-compra.png)

The *Operação* dashboard shows purchases, payments, loading attempts, the outbox, queues and dependencies. Alert rules (stalled outbox, delayed loadings, messages in the DLQ, failures awaiting support, service down) are in [infra/observability](infra/observability/rules.yml).

![Operations dashboard](docs/img/grafana-operacao.png)

Remove the environment, including volumes:

```bash
docker compose down -v
```

### Reliability experiments

With the environment running (Python 3 and Docker; k6 runs in a container):

```bash
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m                  # load
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m --falha broker   # outage under load (processador, broker or api)
python scripts/confiabilidade/backup_restore.py                                # deletes the database volume and restores it
python scripts/confiabilidade/rollback.py --anterior 0.8.0 --nova main         # recreates the environment from scratch
```

Each script checks in the database that no purchase was lost or duplicated and writes its result to `.resultados/`. Results and analysis are in [docs/experimentos](docs/experimentos/). The `confiabilidade` workflow runs them weekly on GitHub Actions and publishes the results in the run summary.

### Tests

```bash
cd apps/api && ./mvnw verify
cd apps/loading-processor && ./mvnw verify
```

The processor tests apply the API migrations from the repository; run them from `apps/loading-processor`.

## Stack

| In use | Next phases |
|---|---|
| Java 25, Spring Boot 4, `JdbcClient` | Kubernetes + Helm (optional) |
| PostgreSQL 17, Flyway | |
| RabbitMQ 4 (quorum queues, DLQ, publisher confirms) | |
| Testcontainers, JUnit 5, Awaitility | |
| Keycloak 26, Spring Security (JWT resource server) | |
| React 19 + TypeScript, Vite, oidc-client-ts, nginx | |
| Vitest, Testing Library, Playwright | |
| Python (payment simulator, demo script) | |
| k6 (load tests) | |
| Docker Compose, GitHub Actions, GitHub Container Registry | |
| Trivy, image SBOM and provenance, Dependabot | |
| OpenTelemetry (Java agent and Collector), Prometheus, Grafana, Loki, Jaeger | |
| Terraform, Azure Container Apps, PostgreSQL Flexible Server, Application Insights | |

Each new technology comes in with a problem it solves. Details in the [roadmap](docs/roadmap.md).

## Documentation (Portuguese)

- [Product](docs/produto.md): problem, users, boundaries and scenarios
- [Business rules](docs/regras-de-negocio.md): states, idempotency, repeated and out-of-order events
- [Architecture](docs/arquitetura.md): components, purchase flow, messaging and data model
- [API](docs/api.md)
- [Azure environment](docs/azure.md): create, use, investigate and remove
- [Architecture decisions](docs/adr/)
- [Failure experiments](docs/experimentos/): hypothesis, procedure, result and evidence
- [Roadmap](docs/roadmap.md)

## Layout

```text
apps/api/                main API (modular monolith, owns the schema)
apps/loading-processor/  RabbitMQ consumer that processes loadings
apps/portal/             web portal (React + TypeScript), served by nginx
apps/payment-simulator/  simulated payment provider page (Python)
docs/                    product, rules, architecture, ADRs, experiments
infra/azure/             Terraform for the Azure environment and subscription setup script
infra/keycloak/          realm (roles, clients and fictional users)
infra/observability/     collector, Prometheus (scraping and alerts), Grafana (data sources and dashboards)
scripts/                 demo, provider simulation, purchase investigation and reliability experiments
docker-compose.yml
```

## Known limitations

- On Azure, RabbitMQ has no persistent disk, and the Grafana alerts and dashboards have not been ported to Azure Monitor ([ADR 0012](docs/adr/0012-azure-container-apps-com-terraform.md)).
- The `transitflow-cli` client uses the *password grant* only for the local scripts; the realm's users, passwords and secrets are for development.
- A token remains valid until it expires (5 minutes), even if the user is deactivated.
- The portal keeps the token in the tab's `sessionStorage`; a BFF with a session cookie would be safer for a real product ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)).
- The API and the processor share the database ([ADR 0006](docs/adr/0006-rabbitmq-e-processador-separado.md)); schema changes must stay compatible with the previous processor version.
- There is no tool yet to replay messages from the DLQ; today this is done from the RabbitMQ management UI.
- The `outbox_event` and `processed_event` tables do not have a cleanup routine yet.
- Traces, logs and metrics stay in the local environment and are lost when it is recreated; alerts notify no one (there is no Alertmanager).
- There are no traces from the browser or the payment simulator: the trace starts at the API.
