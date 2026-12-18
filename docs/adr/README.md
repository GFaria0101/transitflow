# Decisões de arquitetura

Formato: contexto, decisão, alternativas consideradas e consequências. Uma decisão substituída não é apagada; recebe o estado `Substituída por NNNN`.

| ADR | Decisão | Estado |
|---|---|---|
| [0001](0001-monolito-modular.md) | API como monólito modular | Aceita |
| [0002](0002-postgresql-jdbc-flyway.md) | PostgreSQL com SQL explícito (JdbcClient) e Flyway | Aceita |
| [0003](0003-idempotencia-da-compra.md) | Idempotência da compra pela chave única no banco | Aceita |
| [0004](0004-transactional-outbox.md) | Transactional outbox para o evento de carregamento | Aceita |
| [0005](0005-entrega-em-processo-antes-do-broker.md) | Entrega em processo antes do broker | Substituída por 0006 |
| [0006](0006-rabbitmq-e-processador-separado.md) | RabbitMQ e processador de carregamentos separado | Aceita |
| [0007](0007-falha-de-negocio-x-falha-tecnica.md) | Falha de negócio no banco, falha técnica na DLQ | Aceita |
| [0008](0008-keycloak-e-autorizacao.md) | Keycloak e autorização na API | Aceita |
| [0009](0009-portal-spa-com-pkce.md) | Portal como SPA com PKCE e pagamento em página do provedor | Aceita |
| [0010](0010-entrega-com-imagens-promovidas.md) | Entrega com imagens construídas uma vez e promovidas | Aceita |
| [0011](0011-observabilidade.md) | Traces e logs por OpenTelemetry, métricas pelo Prometheus | Aceita |
| [0012](0012-azure-container-apps-com-terraform.md) | Azure Container Apps com Terraform, ambiente descartável | Aceita |
