# Roadmap

| Fase | O que fazer | Critério de conclusão | Estado |
|---|---|---|---|
| 1. Definir o produto | Problema, usuários, regras, limites e cenários | Explicar o projeto em dois minutos | Concluída ([produto](produto.md)) |
| 2. Preparar o repositório | Estrutura, README, decisões de arquitetura | Outra pessoa entender como acompanhar o trabalho | Concluída |
| 3. API e banco | Cartões, catálogo e compras, com migrações | Criar e consultar compras com testes passando | Concluída |
| 4. Integridade | Idempotência, restrições e testes concorrentes | Repetições e concorrência sem duplicidades | Concluída |
| 5. Carregamentos | Broker, outbox, consumidor e falhas | Compra confirmada resulta em um único carregamento | Concluída (RabbitMQ, `loading-processor`, DLQ, [experimentos](experimentos/)) |
| 6. Identidade | Keycloak, perfis e autorização | Passageiro e suporte só acessam o permitido | Concluída ([ADR 0008](adr/0008-keycloak-e-autorizacao.md)) |
| 7. Portal | Telas essenciais (React + TypeScript) | Demonstrar o fluxo sem Postman | Concluída ([ADR 0009](adr/0009-portal-spa-com-pkce.md)) |
| 8. Entrega | Pipeline de testes, imagens e implantação | Alteração validada segue pelo pipeline | Concluída ([ADR 0010](adr/0010-entrega-com-imagens-promovidas.md)); implantação na Azure pelo workflow `azure` |
| 9. Observabilidade | Métricas, logs, traces e dashboards | Localizar uma compra em todos os componentes | Concluída ([ADR 0011](adr/0011-observabilidade.md)) |
| 10. Cloud | Terraform + Azure, deploy e remoção | Reproduzir o ambiente pela documentação | Implementada ([guia](azure.md), [ADR 0012](adr/0012-azure-container-apps-com-terraform.md)); validada no CI sem credenciais, ainda não aplicada numa assinatura |
| 11. Confiabilidade | Carga, falhas, rollback e restauração | Resultados reproduzíveis publicados | Concluída ([experimentos 004 a 007](experimentos/), scripts em `scripts/confiabilidade/`, workflow semanal `confiabilidade`) |
| 12. Portfólio | Demonstração e documentação final | Recrutador entende, técnico consegue avaliar | Pendente |

## Primeiro marco

Uma compra fictícia funcionando localmente, com banco, testes e prevenção de duplicidade. **Concluído.**

## Próximos passos

- Fase 12: demonstração e documentação final.
- Repetir a carga num ambiente com recursos separados e exercitar a restauração para um ponto no tempo (PITR).
- Duas réplicas da API, para um reinício não interromper as vendas ([experimento 005](experimentos/005-falhas-sob-carga.md)).
- Conciliação com o provedor de pagamento para compras pagas e perdidas numa restauração ([experimento 007](experimentos/007-backup-e-restauracao.md)).
- Métrica e alerta da idade do evento mais antigo da outbox.
- Aplicar o Terraform numa assinatura e registrar o resultado (tempo de criação, custo medido, compra de ponta a ponta).
- Na Azure: disco persistente para o RabbitMQ (ou broker gerenciado), segredos no Key Vault e alertas no Azure Monitor.
- Traces do portal (OpenTelemetry no navegador) para o trace começar no clique do passageiro.
- Ferramenta de suporte para inspecionar e reenviar mensagens da DLQ, com auditoria.
- Consulta do suporte para "compras pagas sem carregamento há mais de N minutos" (indicador de negócio).
- Limpeza periódica de `outbox_event` e `processed_event`.
- Telas do suporte para buscar compras por cartão e reenviar mensagens da DLQ.

## Evoluções opcionais

Cada uma só entra com um problema que ela resolva e uma medição antes/depois.

| Tecnologia | Problema |
|---|---|
| Redis | Reduzir latência do catálogo, com estratégia de invalidação |
| Kong | Limites de requisições e políticas de API |
| Kubernetes + Helm | Deploy, limites de recursos e recuperação |
