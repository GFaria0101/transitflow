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

## Planejados

| Cenário | O que demonstrar | Coberto por teste automatizado |
|---|---|---|
| Usuário repete uma compra | Idempotência e resposta consistente | Sim (`PurchaseIdempotencyIT`) |
| Pagamento envia confirmação duplicada | Um único efeito no negócio | Sim (`PaymentCallbackIT`) |
| Sistema de cartões falha temporariamente | Novas tentativas até concluir | Sim (`LoadingRetryIT`) |
| Uma operação falha repetidamente | Investigação e reprocessamento auditado | Sim (`LoadingRetryIT`) |
| Processador fica indisponível | Operações preservadas e processadas depois | Pendente (fase 5) |
| Broker fica indisponível | Eventos publicados depois, sem perda silenciosa | Pendente (fase 5) |
| Consulta fica lenta | Diagnóstico com `EXPLAIN ANALYZE` e comparação | Pendente |
| Release com defeito | Rollback considerando compatibilidade do banco | Pendente |
| Banco precisa ser recuperado | Restauração de backup e tempo de recuperação | Pendente |
| Cartão de outra pessoa | Bloqueio pela autorização | Pendente (fase 6) |
| Muitas compras simultâneas | Capacidade e comportamento sob carga | Pendente |
