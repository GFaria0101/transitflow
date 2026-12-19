# Arquitetura

## Visão geral

A arquitetura final é construída por etapas. A tabela mostra o que já existe e o que entra depois.

| Componente | Responsabilidade | Estado |
|---|---|---|
| **API principal** (`apps/api`) | Usuários, cartões, catálogo, compras, callbacks de pagamento, suporte, outbox | Implementada |
| **Processador de carregamentos** (`apps/loading-processor`) | Consumir `LoadingRequested`, carregar o título, novas tentativas | Implementado |
| **RabbitMQ** | Transportar eventos; fila de falhas (DLQ) | Implementado |
| **PostgreSQL** | Dados transacionais, outbox e auditoria | Implementado |
| **Simulador de pagamentos** (`apps/payment-simulator`) | Página de pagamento hospedada; envia o callback com token próprio | Implementado (Python). `scripts/demo.py` simula atrasos e callbacks repetidos |
| **Keycloak** | Login, perfis e emissão de tokens ([ADR 0008](adr/0008-keycloak-e-autorizacao.md)) | Implementado |
| **Portal web** (`apps/portal`) | Telas do passageiro e do suporte ([ADR 0009](adr/0009-portal-spa-com-pkce.md)) | Implementado (React + TypeScript) |
| **Observabilidade** (`infra/observability`) | Traces e logs via OpenTelemetry Collector para Jaeger e Loki; métricas no Prometheus; dashboards e alertas no Grafana ([ADR 0011](adr/0011-observabilidade.md)) | Implementado |

```mermaid
flowchart LR
  P[Passageiro] -->|navegador| PORTAL[Portal<br/>nginx + React]
  PORTAL -.->|login PKCE| KC[Keycloak]
  PORTAL -->|/api, Bearer +<br/>Idempotency-Key| API[API principal]
  PORTAL -->|redireciona para pagar| SIM
  KC -.->|client credentials| SIM
  API -.->|JWKS| KC
  SIM[Simulador de pagamentos] -->|callback| API
  SUP[Suporte] -->|consulta e reprocessa| PORTAL
  API -->|compra, pagamento,<br/>carregamento, outbox| DB[(PostgreSQL)]
  API -->|relay da outbox<br/>publisher confirms| MQ{{RabbitMQ<br/>transitflow.events}}
  MQ -->|loading.requested| PROC[loading-processor]
  MQ -.->|rejeitadas| DLQ[(loading.requested.dlq)]
  PROC -->|carrega título| CS[Sistema de cartões simulado]
  PROC -->|tentativas e<br/>estado final| DB
```

## Fluxo de uma compra

```mermaid
sequenceDiagram
  autonumber
  participant U as Passageiro
  participant A as API
  participant D as PostgreSQL
  participant S as Simulador
  participant Q as RabbitMQ
  participant L as loading-processor

  U->>A: POST /api/v1/purchases (Idempotency-Key)
  A->>D: INSERT purchase ON CONFLICT DO NOTHING + INSERT payment
  A-->>U: 201 Created (PENDING_PAYMENT)
  S->>A: POST /api/v1/payment-provider/callbacks (CONFIRMED)
  A->>D: processed_event + payment + purchase PAID + loading + outbox_event (1 transação)
  A-->>S: 200 APPLIED
  A->>D: relay: SELECT outbox_event ... FOR UPDATE SKIP LOCKED
  A->>Q: publish LoadingRequested (messageId = eventId)
  Q-->>A: ack (publisher confirm)
  A->>D: published_at = now()
  Q->>L: LoadingRequested
  L->>D: processed_event + lock no loading
  L->>L: chama sistema de cartões
  L->>D: loaded_product + loading COMPLETED + purchase COMPLETED
  L-->>Q: ack
  U->>A: GET /api/v1/purchases/{id}
  A-->>U: COMPLETED
```

## Aplicações e módulos

A API é um monólito modular. Cada pacote em `dev.transitflow` é um módulo; módulos só conversam pelas classes públicas uns dos outros.

| Pacote (API) | Conteúdo |
|---|---|
| `user` | Usuário criado no primeiro acesso a partir do token (`/api/v1/me`) |
| `security` | Validação do JWT, perfis por rota e usuário atual |
| `card` | Cartões virtuais e consulta dos títulos carregados |
| `catalog` | Produtos e preços |
| `purchase` | Criação idempotente e consulta de compras |
| `payment` | Callbacks do simulador de pagamentos |
| `outbox` | Gravação, relay e publicação no RabbitMQ |
| `loading` | Criação do carregamento e reprocessamento pelo suporte |
| `audit` | Registro de ações do suporte |
| `shared` | Erros HTTP, relógio e utilitários |

O `loading-processor` (`dev.transitflow.processor`) contém o consumidor, a lógica de tentativa, o agendador de novas tentativas e o cliente do sistema de cartões. Ele foi extraído porque precisa parar, escalar e falhar independentemente da API ([ADR 0006](adr/0006-rabbitmq-e-processador-separado.md)).

## Mensageria

| Recurso | Tipo | Uso |
|---|---|---|
| `transitflow.events` | exchange topic | Eventos de domínio; routing key = tipo do evento |
| `loading.requested` | fila quorum | `LoadingRequested`; dead-letter para a DLX |
| `transitflow.events.dlx` | exchange direct | Recebe mensagens rejeitadas |
| `loading.requested.dlq` | fila quorum | Mensagens que falharam tecnicamente, para investigação |

Garantias: publicação confirmada pelo broker, entrega pelo menos uma vez, deduplicação no consumidor por `processed_event` e unicidade de `loaded_product.purchase_id`. A ordem das mensagens não é necessária para a correção: cada carregamento é independente.

Capacidade medida (máquina de desenvolvimento, [experimento 004](experimentos/004-carga.md)): o relay envia cada lote de 50 eventos de uma vez e espera as confirmações em seguida; o processador consome com 2 consumidores. A 100 compras/s o título sai ~0,4 s (p50) depois do pagamento.

## Observabilidade

| Sinal | Origem | Destino | Uso |
|---|---|---|---|
| Traces | Agente OpenTelemetry na API e no processador | Collector → Jaeger | Seguir uma compra da requisição ao carregamento |
| Logs | Logback via agente (pares chave-valor como atributos) | Collector → Loki | Eventos de negócio com `purchase_id` e `loading_id` |
| Métricas | `/actuator/prometheus` e plugin do RabbitMQ | Prometheus | Dashboards e regras de alerta |

O contexto do trace é gravado com o evento em `outbox_event.trace_parent`. O relay publica como continuação desse contexto e o agente o propaga nos cabeçalhos da mensagem, então requisição de pagamento, publicação e consumo formam um único trace. Novas tentativas agendadas iniciam traces próprios com os mesmos atributos `transitflow.purchase_id` e `transitflow.loading_id`.

| Métrica | O que responde |
|---|---|
| `transitflow_purchase_requests_total{product,result}` | Quantas compras foram criadas e quantas repetições foram absorvidas |
| `transitflow_payment_callbacks_total{result,outcome}` | Pagamentos confirmados, recusados e callbacks duplicados |
| `transitflow_loading_attempts_total{outcome}` | Tentativas concluídas, reagendadas e falhas definitivas |
| `transitflow_loading_completion_seconds` | Tempo do pedido de carregamento ao título no cartão |
| `transitflow_cardsystem_calls_seconds{result}` | Latência e disponibilidade do sistema de cartões |
| `transitflow_outbox_pending`, `transitflow_outbox_oldest_pending_age_seconds` | Se a outbox está escoando |
| `transitflow_outbox_publications_total{outcome}` | Publicações confirmadas e falhas do relay |
| `transitflow_loadings_overdue`, `transitflow_loadings_failed` | Carregamentos atrasados e aguardando o suporte |

## Ambientes

| | Local (Docker Compose) | Azure ([guia](azure.md)) |
|---|---|---|
| Aplicações | Contêineres na mesma rede do Compose | Container Apps no mesmo ambiente, uma réplica cada |
| Entrada pública | Portas em `127.0.0.1` | HTTPS só para portal, Keycloak e simulador |
| PostgreSQL | Contêiner com volume | Flexible Server gerenciado, sem acesso público, backups de 7 dias |
| RabbitMQ | Contêiner com volume | Container App com ingress TCP interno, sem volume |
| Segredos | Valores de desenvolvimento do repositório | Gerados pelo Terraform por ambiente |
| Observabilidade | Collector → Jaeger, Loki; Prometheus; Grafana | Collector → Application Insights (traces, logs e métricas) |

As imagens são as mesmas nos dois: o que muda vem de variáveis de ambiente, inclusive os endereços que o portal entrega ao navegador (`/config.js`).

## Modelo de dados

```mermaid
erDiagram
  app_user ||--o{ card : possui
  card ||--o{ purchase : recebe
  product ||--o{ purchase : vendido_em
  purchase ||--|| payment : tem
  purchase ||--o| loading : gera
  purchase ||--o| loaded_product : origina
  card ||--o{ loaded_product : contem
  product ||--o{ loaded_product : define

  purchase {
    uuid id PK
    varchar idempotency_key UK
    char request_hash
    numeric amount
    varchar status
  }
  payment {
    uuid id PK
    uuid purchase_id UK
    varchar provider_reference UK
    varchar status
  }
  loading {
    uuid id PK
    uuid purchase_id UK
    varchar status
    int attempts
    timestamptz next_attempt_at
  }
  loaded_product {
    uuid id PK
    uuid purchase_id UK
    timestamptz valid_until
    int trips_remaining
  }
```

Tabelas de infraestrutura:

| Tabela | Uso |
|---|---|
| `outbox_event` | Eventos gravados na mesma transação da mudança de negócio, publicados depois |
| `processed_event` | Chave `(consumer, event_id)` para descartar entregas repetidas |
| `audit_entry` | Ator, ação, instante, motivo e referência da operação |

As garantias de integridade ficam no banco, não só no código: chaves únicas (`idempotency_key`, `provider_reference`, `loading.purchase_id`, `loaded_product.purchase_id`), `CHECK` nos estados e valores, e chaves estrangeiras.

O esquema é versionado com Flyway em `apps/api/src/main/resources/db/migration` e aplicado pela API. A divisão de escrita entre API e processador está no [ADR 0006](adr/0006-rabbitmq-e-processador-separado.md).

## Decisões

Ver [adr/](adr/).
