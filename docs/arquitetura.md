# Arquitetura

## Visão geral

A arquitetura final é construída por etapas. A tabela mostra o que já existe e o que entra depois.

| Componente | Responsabilidade | Estado |
|---|---|---|
| **API principal** (`apps/api`) | Usuários, cartões, catálogo, compras, callbacks de pagamento, suporte | Implementada |
| **Processador de carregamentos** | Consumir `LoadingRequested` e carregar o título | Módulo dentro da API (fase 5 separa) |
| **Simulador de pagamentos** | Confirmar, recusar, atrasar e repetir respostas | Script Python (`scripts/`) |
| **PostgreSQL** | Dados transacionais, outbox e auditoria | Implementado |
| **Broker de mensagens** | Transportar eventos entre componentes | Fase 5 (RabbitMQ) |
| **Keycloak** | Login e perfis | Fase 6 |
| **Portal web** | Telas do passageiro e do suporte | Fase 7 |

```mermaid
flowchart LR
  P[Passageiro] -->|POST /purchases<br/>Idempotency-Key| API[API principal]
  SIM[Simulador de pagamentos] -->|callback| API
  API --> DB[(PostgreSQL)]
  DB -->|outbox_event| RELAY[Relay da outbox]
  RELAY -->|LoadingRequested| PROC[Processador de carregamentos]
  PROC -->|carrega título| CS[Sistema de cartões simulado]
  PROC --> DB
  SUP[Suporte] -->|consulta e reprocessa| API
```

## Fluxo de uma compra

```mermaid
sequenceDiagram
  autonumber
  participant U as Passageiro
  participant A as API
  participant D as PostgreSQL
  participant S as Simulador
  participant R as Relay da outbox
  participant L as Processador

  U->>A: POST /api/v1/purchases (Idempotency-Key)
  A->>D: INSERT purchase ON CONFLICT DO NOTHING + INSERT payment
  A-->>U: 201 Created (PENDING_PAYMENT)
  S->>A: POST /api/v1/payment-provider/callbacks (CONFIRMED)
  A->>D: processed_event + payment + purchase PAID + loading + outbox_event (1 transação)
  A-->>S: 200 APPLIED
  R->>D: SELECT outbox_event ... FOR UPDATE SKIP LOCKED
  R->>L: LoadingRequested
  L->>D: processed_event + lock no loading
  L->>L: chama sistema de cartões
  L->>D: loaded_product + loading COMPLETED + purchase COMPLETED
  U->>A: GET /api/v1/purchases/{id}
  A-->>U: COMPLETED
```

## Módulos da API

A API é um monólito modular. Cada pacote em `dev.transitflow` é um módulo; módulos só conversam pelas classes públicas uns dos outros, e não existem tabelas compartilhadas para escrita entre módulos, exceto onde o fluxo exige a mesma transação (confirmação de pagamento → carregamento + outbox).

| Pacote | Conteúdo |
|---|---|
| `user` | Cadastro mínimo do usuário (até a entrada do Keycloak) |
| `card` | Cartões virtuais e títulos carregados |
| `catalog` | Produtos e preços |
| `purchase` | Criação idempotente e consulta de compras |
| `payment` | Callbacks do simulador de pagamentos |
| `outbox` | Gravação e publicação confiável de eventos |
| `loading` | Processamento, novas tentativas e reprocessamento |
| `audit` | Registro de ações do suporte |
| `shared` | Erros HTTP, relógio e utilitários |

Novos serviços só são extraídos quando houver um motivo registrado num ADR. O primeiro candidato é o processador de carregamentos, na fase 5.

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

O esquema é versionado com Flyway em `apps/api/src/main/resources/db/migration`.

## Decisões

Ver [adr/](adr/).
