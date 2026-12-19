# Experimentos de falha

Cada experimento fica num arquivo `NNN-titulo.md` com a estrutura abaixo. O resultado sempre diz em qual ambiente e sob qual carga foi obtido.

```markdown
# NNN - Título

**Data:** AAAA-MM-DD · **Ambiente:** (máquina, versões, Docker/cluster) · **Carga:** (requisições, concorrência)

## Hipótese
O que se espera que aconteça.

## Procedimento
Passos e comandos exatos para reproduzir.

## Resultado
O que aconteceu, com números.

## Evidência
Logs, consultas SQL, prints de dashboard, saída de testes.

## Melhoria necessária
O que mudar, e o ticket ou commit correspondente.
```

## Executados

| # | Cenário | Resultado |
|---|---|---|
| [001](001-broker-indisponivel.md) | Broker indisponível | Compra aceita, um único título; após as melhorias, 5 avisos no log (antes 40) e conclusão 8 s depois de o broker voltar |
| [002](002-processador-indisponivel.md) | Processador indisponível | 3 compras retidas na fila, concluídas 5 s após o processador voltar |
| [003](003-mensagem-invalida-dlq.md) | Mensagem que falha repetidamente | 3 tentativas e encaminhamento para a DLQ, sem efeito no banco |
| [004](004-carga.md) | Compras simultâneas (50 a 150/s) | Relay da outbox limitava a ~60 eventos/s; corrigido, título em 0,4 s (p50) a 100/s. Sustenta 50/s dentro dos limites nesta máquina; nenhuma compra perdida ou duplicada até 150/s |
| [005](005-falhas-sob-carga.md) | Queda do processador, do broker e da API com 50 compras/s | Nenhuma compra perdida nem título duplicado; API fora 26 s por causa da inicialização (1274 requisições com erro) |
| [006](006-rollback-de-versao.md) | Atualização e rollback de versão com eventos em andamento | Rollback 0.8.0 ↔ atual sem perder dados; achou e corrigiu migração de demonstração que bloqueava atualizações no perfil local |
| [007](007-backup-e-restauracao.md) | Perda do banco e restauração de backup | 9 de 9 tabelas idênticas ao backup, RTO 68 s, compras posteriores ao backup perdidas (RPO) |

Os experimentos 004 a 007 têm scripts em [`scripts/confiabilidade/`](../../scripts/confiabilidade/) e rodam toda semana no workflow [`confiabilidade`](../../.github/workflows/confiabilidade.yml), com os resultados em JSON publicados como artefato.

## Cobertos por testes automatizados

| Cenário | Teste |
|---|---|
| Usuário repete uma compra | `PurchaseIdempotencyIT` (API) |
| Pagamento envia confirmação duplicada | `PaymentCallbackIT` (API) |
| Evento reentregue ou republicado | `LoadingConsumerIT` (processador) |
| Sistema de cartões falha temporariamente | `LoadingConsumerIT` (processador) |
| Falhas esgotadas e reprocessamento auditado | `LoadingConsumerIT` (processador) e `SupportReprocessIT` (API) |
| Mensagem inválida vai para a DLQ | `LoadingConsumerIT` (processador) |
| Usuário tenta consultar cartão de outra pessoa | `AuthorizationIT` (API) e `scripts/demo.py` no CI |

## Pendentes

| Cenário | O que demonstrar |
|---|---|
| Consulta fica lenta | Diagnóstico com `EXPLAIN ANALYZE` e comparação |
| Carga num ambiente com recursos separados | Capacidade sem o gerador de carga e o banco dividindo a máquina (Azure) |
| Restauração para um ponto no tempo | PITR do PostgreSQL gerenciado e o RPO resultante |
