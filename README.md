# TransitFlow

**Plataforma fictícia de bilhética digital: compras e carregamentos assíncronos, com idempotência, outbox transacional, RabbitMQ, Keycloak e recuperação de falhas.**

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
| Passageiro só vê o que é dele | JWT do Keycloak validado (emissor, audiência, expiração), perfil por rota e dono do recurso; recurso alheio responde `404` ([ADR 0008](docs/adr/0008-keycloak-e-autorizacao.md)) | `AuthorizationIT`, teste ponta a ponta |
| Cada ator só faz o seu papel | Perfis `passenger`, `support`, `admin`, `payment-provider`; ator da auditoria vem do token | `AuthorizationIT`, `SupportReprocessIT`, `ProductAdminIT` |
| Repetir a compra depois de falha de rede não cobra duas vezes | O portal cria a `Idempotency-Key` na primeira tentativa e a reaproveita | `BuyPage.test.tsx` |
| Fluxo completo pelo navegador | Login no Keycloak, compra, pagamento na página do provedor e acompanhamento ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)) | Playwright no CI |
| O que é publicado é o que foi testado | Imagens construídas uma vez por commit, testadas de ponta a ponta já publicadas e promovidas pelo digest; a release sobe numa máquina limpa sem o código ([ADR 0010](docs/adr/0010-entrega-com-imagens-promovidas.md)) | Workflows `ci` e `release` |
| Dinheiro sem ponto flutuante | `NUMERIC(10,2)`, `BigDecimal`, JSON como string decimal | `PurchaseIdempotencyIT` |

Os testes de integração rodam contra PostgreSQL e RabbitMQ reais com Testcontainers. O CI também sobe o ambiente completo com Docker Compose e executa o fluxo de compra de ponta a ponta, pelo navegador (Playwright) e pelo script de demonstração.

## Executar

**Requisitos:** Docker. Python 3 só para o script de demonstração; Java 25 e Node 24 só para rodar os testes fora do Docker.

Com as imagens de uma versão publicada (nada é compilado):

```bash
TRANSITFLOW_VERSION=0.8.0 docker compose up -d --no-build --wait
```

Ou a partir do código:

```bash
docker compose up -d --build --wait
```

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

Para ver as novas tentativas, suba o processador com falhas simuladas no sistema de cartões:

```bash
CARD_SYSTEM_FAILURE_RATE=0.6 docker compose up -d --wait loading-processor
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

Remover o ambiente, incluindo os volumes:

```bash
docker compose down -v
```

### Testes

```bash
cd apps/api && ./mvnw verify
cd apps/loading-processor && ./mvnw verify
```

Os testes do processador aplicam as migrações da API a partir do repositório; rode-os a partir de `apps/loading-processor`.

## Stack

| Em uso | Próximas fases |
|---|---|
| Java 25, Spring Boot 4, `JdbcClient` | Terraform + Azure |
| PostgreSQL 17, Flyway | Kubernetes + Helm |
| RabbitMQ 4 (filas quorum, DLQ, publisher confirms) | OpenTelemetry, Prometheus, Grafana, Loki, Jaeger |
| Testcontainers, JUnit 5, Awaitility | |
| Keycloak 26, Spring Security (resource server JWT) | |
| React 19 + TypeScript, Vite, oidc-client-ts, nginx | |
| Vitest, Testing Library, Playwright | |
| Python (simulador de pagamentos, script de demonstração) | |
| Docker Compose, GitHub Actions, GitHub Container Registry | |
| Trivy, SBOM e proveniência das imagens, Dependabot | |

Cada tecnologia nova entra com um problema que ela resolve. Detalhes em [roadmap](docs/roadmap.md).

## Documentação

- [Produto](docs/produto.md): problema, usuários, limites e cenários
- [Regras de negócio](docs/regras-de-negocio.md): estados, idempotência, eventos repetidos e fora de ordem
- [Arquitetura](docs/arquitetura.md): componentes, fluxo da compra, mensageria e modelo de dados
- [API](docs/api.md)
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
infra/keycloak/          realm de desenvolvimento (perfis, clientes e usuários fictícios)
scripts/                 demonstração e simulação do provedor de pagamentos
docker-compose.yml
```

## Limitações conhecidas

- Ainda não há implantação em nuvem: a versão publicada roda com Docker Compose (fase 10).
- O cliente `transitflow-cli` usa *password grant* só para os scripts locais; usuários, senhas e segredos do realm são de desenvolvimento.
- Um token continua válido até expirar (5 minutos) mesmo se o usuário for desativado.
- O portal guarda o token no `sessionStorage` da aba; um BFF com cookie de sessão seria mais seguro para um produto real ([ADR 0009](docs/adr/0009-portal-spa-com-pkce.md)).
- API e processador compartilham o banco ([ADR 0006](docs/adr/0006-rabbitmq-e-processador-separado.md)); mudanças de esquema precisam ser compatíveis com a versão anterior do processador.
- Ainda não há ferramenta para reenviar mensagens da DLQ; hoje isso é feito pelo painel do RabbitMQ.
- As tabelas `outbox_event` e `processed_event` ainda não têm rotina de limpeza.
- Ainda não há métricas nem rastreamento distribuído.
