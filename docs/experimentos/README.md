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
| Release com defeito | Rollback considerando compatibilidade do banco |
| Banco precisa ser recuperado | Restauração de backup e tempo de recuperação |

| Muitas compras simultâneas | Capacidade e comportamento sob carga |
