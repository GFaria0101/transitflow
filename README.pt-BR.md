# TransitFlow

[English](README.md) · **Português (Brasil)**

**Plataforma fictícia de bilhética digital: compras e carregamentos assíncronos, com idempotência, outbox transacional, RabbitMQ, Keycloak, recuperação de falhas e observabilidade de ponta a ponta.**

[![ci](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml/badge.svg)](https://github.com/GFaria0101/transitflow/actions/workflows/ci.yml)
[![release](https://img.shields.io/github/v/release/GFaria0101/transitflow)](https://github.com/GFaria0101/transitflow/releases)

Uma empresa de transportes (fictícia) vende passes mensais e viagens avulsas que são carregados em cartões virtuais. **Pagamento confirmado e carregamento concluído são estados separados**: o pagamento pode ser confirmado duas vezes, chegar fora de ordem ou ser seguido por uma falha no sistema de cartões; o broker ou o processador podem cair. O projeto mostra como tratar esses casos sem cobrar ou carregar em dobro, e como o suporte investiga e recupera o que falhou.

Todos os dados, empresas, preços e regras são fictícios.

```mermaid
flowchart LR
  P[Passageiro] --> PORTAL[Portal React]
  SUP[Suporte] -->|reprocessa com auditoria| PORTAL
  PORTAL -.->|login PKCE| KC[Keycloak]
  PORTAL -->|Bearer + Idempotency-Key| API[API]
  PORTAL -->|paga| SIM[Simulador de pagamentos]
  SIM -->|callback| API
  API --> DB[(PostgreSQL)]
  API -->|outbox + publisher confirms| MQ{{RabbitMQ}}
  MQ -->|loading.requested| PROC[loading-processor]
  MQ -.->|falhas técnicas| DLQ[(DLQ)]
  PROC -->|novas tentativas| PROC
  PROC --> DB
```

## O que já funciona

| Garantia | Como | Evidência |
|---|---|---|
| Compra repetida não duplica | `Idempotency-Key` única + `INSERT ... ON CONFLICT DO NOTHING`; 20 requisições simultâneas geram uma compra | `PurchaseIdempotencyIT` |
| Confirmação duplicada tem um único efeito | `processed_event` por `eventId` + transição condicionada a `PENDING` | `PaymentCallbackIT` |
| Recusa fora de ordem não desfaz a confirmação | O primeiro resultado final vence | `PaymentCallbackIT` |
| Confirmação e evento nunca se separam | Transactional outbox na mesma transação ([ADR 0004](docs/adr/0004-transactional-outbox.md)) | `OutboxPublishIT` |
| Broker fora do ar não perde eventos | Evento só sai da outbox após o ack do RabbitMQ; espera crescente entre tentativas | [Experimento 001](docs/experimentos/001-broker-indisponivel.md) |
| Processador fora do ar não afeta vendas | Fila durável; carregamento retomado quando ele volta | [Experimento 002](docs/experimentos/002-processador-indisponivel.md) |
| Reentrega não carrega duas vezes | Consumidor idempotente + `loaded_product.purchase_id` único | `LoadingConsumerIT` |
| Falhas temporárias são retentadas | Backoff exponencial com limite, `FOR UPDATE SKIP LOCKED` | `LoadingConsumerIT` |
| Falhas esgotadas vão para o suporte | Estado `FAILED`, reprocessamento com motivo e auditoria | `LoadingConsumerIT`, `SupportReprocessIT` |
| Mensagem inválida não trava a fila | 3 tentativas e fila de falhas ([ADR 0007](docs/adr/0007-falha-de-negocio-x-falha-tecnica.md)) | `LoadingConsumerIT`, [experimento 003](docs/experimentos/003-mensagem-invalida-dlq.md) |
| Compras simultâneas sem perda nem duplicidade | Relay da outbox com confirmações em lote; processador com 2 consumidores. 50 compras/s dentro dos limites nesta máquina, título em ~0,4 s | [Experimento 004](docs/experimentos/004-carga.md) (k6) |
| Quedas durante a carga não perdem compras | Processador, broker e API derrubados com 50 compras/s; nenhum título duplicado | [Experimento 005](docs/experimentos/005-falhas-sob-carga.md) |
| Uma release pode ser revertida sem restaurar o banco | Migrações só acrescentam; a versão anterior publica eventos gravados pela nova | [Experimento 006](docs/experimentos/006-rollback-de-versao.md) |
| O banco pode ser recuperado de backup | `pg_dump`/`pg_restore` conferidos tabela a tabela; RTO e RPO medidos | [Experimento 007](docs/experimentos/007-backup-e-restauracao.md) |
| Passageiro só vê o que é dele | JWT do Keycloak validado (emissor, audiência, expiração), perfil por rota e dono do recurso; recurso alheio responde `404` ([ADR 0008](docs/adr/0008-keycloak-e-autorizacao.md)) | `AuthorizationIT`, teste ponta a ponta |
| Cada ator só faz o seu papel | Perfis `passenger`, `support`, `admin`, `payment-provider`; ator da auditoria vem do token | `AuthorizationIT`, `SupportReprocessIT`, `ProductAdminIT` |
| Repetir a compra depois de falha de rede não cobra duas vezes | O portal cria a `Idempotency-Key` na primeira tentativa e a reaproveita | `BuyPage.test.tsx` |
| Fluxo completo pelo navegador | Login no Keycloak, compra, pagamento na página do provedor e acompanhamento ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)) | Playwright no CI |
| O ambiente na nuvem é reproduzível e descartável | Terraform cria rede, banco privado e Container Apps com as imagens publicadas; segredos gerados por ambiente; validação a cada commit e compra de ponta a ponta depois do `apply` ([ADR 0012](docs/adr/0012-azure-container-apps-com-terraform.md)) | `terraform test` (provedor simulado) no CI; ainda não aplicado numa assinatura |
| Uma compra é localizável em todos os componentes | Trace atravessa API, outbox, RabbitMQ e processador; spans e logs carregam o id da compra ([ADR 0011](docs/adr/0011-observabilidade.md)) | `trace_purchase.py` no CI |
| O que é publicado é o que foi testado | Imagens construídas uma vez por commit, testadas de ponta a ponta já publicadas e promovidas pelo digest; a release sobe numa máquina limpa sem o código ([ADR 0010](docs/adr/0010-entrega-com-imagens-promovidas.md)) | Workflows `ci` e `release` |
| Dinheiro sem ponto flutuante | `NUMERIC(10,2)`, `BigDecimal`, JSON como string decimal | `PurchaseIdempotencyIT` |

Os testes de integração rodam contra PostgreSQL e RabbitMQ reais com Testcontainers. O CI também sobe o ambiente completo com Docker Compose e executa o fluxo de compra de ponta a ponta, pelo navegador (Playwright) e pelo script de demonstração.

## Executar

**Requisitos:** Docker. Python 3 só para o script de demonstração; Java 25 e Node 24 só para rodar os testes fora do Docker.

Com as imagens de uma versão publicada (nada é compilado):

```bash
TRANSITFLOW_VERSION=0.11.0 docker compose up -d --no-build --wait
```

Ou a partir do código:

```bash
docker compose up -d --build --wait
```

Na Azure, com Terraform: [docs/azure.md](docs/azure.md) mostra como criar o ambiente na sua assinatura, fazer uma compra e remover tudo.

Abra http://localhost:5173, clique em **Entrar** e use um dos usuários de desenvolvimento ([infra/keycloak](infra/keycloak/README.md)): `ana` ou `bruno` (passageiros) e `carla` (suporte). Emita um cartão, compre um título, confirme ou recuse na página do provedor simulado e acompanhe o carregamento.

![Compra concluída no portal](docs/img/portal-compra.png)

O mesmo fluxo pela linha de comando, com callback repetido:

```bash
python scripts/demo.py --duplicate-callback
```

Saída resumida (a passageira `ana` compra; o simulador confirma com o próprio token):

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

Para ver as novas tentativas, suba o processador com falhas simuladas no sistema de cartões. Aqui as 2 primeiras tentativas de cada carregamento falham; `CARD_SYSTEM_FAILURE_RATE=0.6` sorteia as falhas, e aí um carregamento pode esgotar as 5 tentativas:

```bash
CARD_SYSTEM_FAILURES_PER_LOADING=2 docker compose up -d --wait loading-processor
python scripts/demo.py --product SINGLE_TRIP
```

```text
compra=PAID carregamento=RETRY_SCHEDULED tentativas=1 erro=Sistema de cartões indisponível (falha simulada)
compra=PAID carregamento=RETRY_SCHEDULED tentativas=2 erro=Sistema de cartões indisponível (falha simulada)
compra=COMPLETED carregamento=COMPLETED tentativas=3
```

| Serviço | Endereço |
|---|---|
| Portal | http://localhost:5173 |
| API | http://localhost:8080 |
| loading-processor (health) | http://localhost:8081/actuator/health |
| Painel do RabbitMQ | http://localhost:15672 (`transitflow` / `transitflow`) |
| Keycloak | http://localhost:8180 (usuários de desenvolvimento em [infra/keycloak](infra/keycloak/README.md)) |
| Simulador de pagamentos | http://localhost:8090 |
| Grafana (dashboards *Operação* e *Investigar uma compra*) | http://localhost:3000 |
| Jaeger (traces) | http://localhost:16686 |
| Prometheus (métricas e alertas) | http://localhost:9090 |

### Investigar uma compra

O script de demonstração imprime o id da compra no fim (`compra: <id>`). Com ele:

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

A compra, a confirmação, a publicação da outbox e a primeira tentativa no processador ficam no mesmo trace (3), mesmo com a publicação acontecendo em outra thread. Cada nova tentativa agendada é um trace próprio, encontrado pelo mesmo id.

O mesmo pelo Grafana, no dashboard *Investigar uma compra*: logs da API e do processador e os traces de cada um, com link para o Jaeger.

![Investigar uma compra no Grafana](docs/img/grafana-compra.png)

O dashboard *Operação* mostra compras, pagamentos, tentativas de carregamento, outbox, filas e dependências. As regras de alerta (outbox parada, carregamentos atrasados, DLQ com mensagens, falhas aguardando o suporte, serviço fora do ar) ficam em [infra/observability](infra/observability/rules.yml).

![Dashboard de operação](docs/img/grafana-operacao.png)

Remover o ambiente, incluindo os volumes:

```bash
docker compose down -v
```

### Experimentos de confiabilidade

Com o ambiente no ar (Python 3 e Docker; o k6 roda em contêiner):

```bash
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m                  # carga
python scripts/confiabilidade/carga.py --taxa 50 --duracao 1m --falha broker   # queda durante a carga (processador, broker ou api)
python scripts/confiabilidade/backup_restore.py                                # apaga o volume do banco e restaura
python scripts/confiabilidade/rollback.py --anterior 0.8.0 --nova main         # recria o ambiente do zero
```

Cada script confere no banco que nenhuma compra se perdeu ou duplicou e grava o resultado em `.resultados/`. Os resultados e a análise estão em [docs/experimentos](docs/experimentos/). O workflow `confiabilidade` os executa toda semana no GitHub Actions e publica os resultados no resumo da execução.

### Testes

```bash
cd apps/api && ./mvnw verify
cd apps/loading-processor && ./mvnw verify
```

Os testes do processador aplicam as migrações da API a partir do repositório; rode-os a partir de `apps/loading-processor`.

## Stack

| Em uso | Próximas fases |
|---|---|
| Java 25, Spring Boot 4, `JdbcClient` | Kubernetes + Helm (opcional) |
| PostgreSQL 17, Flyway | |
| RabbitMQ 4 (filas quorum, DLQ, publisher confirms) | |
| Testcontainers, JUnit 5, Awaitility | |
| Keycloak 26, Spring Security (resource server JWT) | |
| React 19 + TypeScript, Vite, oidc-client-ts, nginx | |
| Vitest, Testing Library, Playwright | |
| Python (simulador de pagamentos, script de demonstração) | |
| k6 (testes de carga) | |
| Docker Compose, GitHub Actions, GitHub Container Registry | |
| Trivy, SBOM e proveniência das imagens, Dependabot | |
| OpenTelemetry (agente Java e Collector), Prometheus, Grafana, Loki, Jaeger | |
| Terraform, Azure Container Apps, PostgreSQL Flexible Server, Application Insights | |

Cada tecnologia nova entra com um problema que ela resolve. Detalhes em [roadmap](docs/roadmap.md).

## Documentação

- [Produto](docs/produto.md): problema, usuários, limites e cenários
- [Regras de negócio](docs/regras-de-negocio.md): estados, idempotência, eventos repetidos e fora de ordem
- [Arquitetura](docs/arquitetura.md): componentes, fluxo da compra, mensageria e modelo de dados
- [API](docs/api.md)
- [Ambiente na Azure](docs/azure.md): criar, usar, investigar e remover
- [Decisões de arquitetura](docs/adr/)
- [Experimentos de falha](docs/experimentos/): hipótese, procedimento, resultado e evidência
- [Roadmap](docs/roadmap.md)

## Estrutura

```text
apps/api/                API principal (monólito modular, dona do esquema)
apps/loading-processor/  consumidor do RabbitMQ e processamento de carregamentos
apps/portal/             portal web (React + TypeScript), servido por nginx
apps/payment-simulator/  página de pagamento do provedor simulado (Python)
docs/                    produto, regras, arquitetura, ADRs, experimentos
infra/azure/             Terraform do ambiente na Azure e script de preparação da assinatura
infra/keycloak/          realm (perfis, clientes e usuários fictícios)
infra/observability/     coletor, Prometheus (coleta e alertas), Grafana (fontes e dashboards)
scripts/                 demonstração, simulação do provedor, investigação de uma compra e experimentos de confiabilidade
docker-compose.yml
```

## Limitações conhecidas

- Na Azure, o RabbitMQ não tem disco persistente e os alertas e dashboards do Grafana não foram portados para o Azure Monitor ([ADR 0012](docs/adr/0012-azure-container-apps-com-terraform.md)).
- O cliente `transitflow-cli` usa *password grant* só para os scripts locais; usuários, senhas e segredos do realm são de desenvolvimento.
- Um token continua válido até expirar (5 minutos) mesmo se o usuário for desativado.
- O portal guarda o token no `sessionStorage` da aba; um BFF com cookie de sessão seria mais seguro para um produto real ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)).
- API e processador compartilham o banco ([ADR 0006](docs/adr/0006-rabbitmq-e-processador-separado.md)); mudanças de esquema precisam ser compatíveis com a versão anterior do processador.
- Ainda não há ferramenta para reenviar mensagens da DLQ; hoje isso é feito pelo painel do RabbitMQ.
- As tabelas `outbox_event` e `processed_event` ainda não têm rotina de limpeza.
- Traces, logs e métricas ficam no ambiente local e somem ao recriá-lo; os alertas não notificam ninguém (não há Alertmanager).
- Não há traces do navegador nem do simulador de pagamento: o trace começa na API.
