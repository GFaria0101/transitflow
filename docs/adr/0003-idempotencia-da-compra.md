# 0003 - Idempotência da compra pela chave única no banco

**Estado:** Aceita

## Contexto

O passageiro pode repetir o envio (clique duplo, timeout, retry do cliente). Duas requisições iguais podem chegar ao mesmo tempo em instâncias diferentes da API.

## Decisão

- O cliente envia `Idempotency-Key`. A chave é `UNIQUE` em `purchase`.
- A inserção usa `INSERT ... ON CONFLICT (idempotency_key) DO NOTHING RETURNING id`. Se nada for inserido, a compra existente é lida e devolvida.
- Um hash SHA-256 do pedido é guardado com a chave. Reutilizar a chave com outro pedido é erro `422`.
- A primeira resposta é `201`; as repetições são `200` com `Idempotent-Replayed: true`.

Em `READ COMMITTED`, a segunda transação concorrente espera a primeira terminar no `ON CONFLICT` e, depois, enxerga a linha confirmada no `SELECT` seguinte.

## Alternativas consideradas

- **Verificar antes de inserir (`SELECT` e depois `INSERT`):** tem condição de corrida entre as duas instruções.
- **Lock distribuído (Redis):** mais uma peça de infraestrutura para um problema que a restrição única resolve.
- **Capturar a violação de chave única:** funciona, mas a exceção aborta a transação no PostgreSQL e exige uma segunda transação.

## Consequências

- As chaves não expiram nesta versão. Uma limpeza periódica pode ser adicionada se o volume justificar.
- Coberto por `PurchaseIdempotencyIT`, incluindo 20 requisições simultâneas com a mesma chave.
