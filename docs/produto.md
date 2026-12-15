# Produto

## O problema

Uma empresa de transportes (fictícia) vende títulos digitais: passes mensais e viagens avulsas. O passageiro compra pelo portal e o título é carregado num cartão virtual.

Na prática, a venda e o carregamento são etapas diferentes. O pagamento pode ser confirmado e o carregamento falhar logo depois; a confirmação do pagamento pode chegar duas vezes; o serviço que carrega o cartão pode ficar indisponível. Quando isso acontece, o passageiro precisa saber o estado real da compra e o suporte precisa conseguir investigar e corrigir sem gerar cobranças ou títulos duplicados.

O TransitFlow é uma plataforma de demonstração construída em torno desse problema. Todos os dados, empresas, preços e regras são fictícios.

## Explicação em dois minutos

> O passageiro escolhe um cartão e um título e envia a compra com uma chave de idempotência. A API grava a compra e cria um pagamento pendente. O simulador de pagamentos responde de forma assíncrona: confirma, recusa, atrasa ou repete a resposta.
>
> Quando o pagamento é confirmado, a mesma transação de banco que muda o estado da compra grava uma solicitação de carregamento e um evento na tabela de saída (*transactional outbox*). Um processo separado publica esse evento e o processador de carregamentos executa a operação no cartão.
>
> Falhas temporárias geram novas tentativas com intervalo crescente. Depois do limite, o carregamento fica como falhado e aparece na fila de investigação do suporte. O reprocessamento exige um motivo e fica registrado na auditoria.
>
> Pagamento confirmado e carregamento concluído são estados separados. Compras e confirmações repetidas nunca produzem dois títulos.

## Usuários

| Público | O que pode fazer |
|---|---|
| **Passageiro** | Consultar cartões, comprar um título, acompanhar o carregamento e consultar o histórico |
| **Operador de suporte** | Pesquisar compras e carregamentos, identificar falhas e reprocessar carregamentos |
| **Administrador** | Gerenciar catálogo e permissões, consultar auditoria |

## Regras de negócio

Detalhadas em [regras-de-negocio.md](regras-de-negocio.md). Em resumo:

- Cada usuário pode ter vários cartões virtuais.
- O catálogo começa com dois títulos: passe mensal e viagem avulsa.
- Cada compra tem um identificador único e uma chave de idempotência.
- Uma compra só gera carregamento depois da confirmação do pagamento.
- Um carregamento repetido não adiciona o mesmo título duas vezes.
- Falhas temporárias geram novas tentativas, com limite.
- Reprocessamentos ficam registrados na auditoria.
- Valores monetários usam `NUMERIC` no banco e `BigDecimal` no código.

## Limites da primeira versão

- Sem dinheiro real, sem integração com meios de pagamento e sem cartões físicos.
- Sem autenticação até a fase 6; até lá o ator do suporte é informado num cabeçalho.
- O evento de carregamento é entregue dentro do próprio processo; o broker entra na fase 5 (ver [ADR 0005](adr/0005-entrega-em-processo-antes-do-broker.md)).

## Cenários principais

| # | Cenário | Resultado esperado |
|---|---|---|
| 1 | Compra de passe mensal com pagamento confirmado | Compra `COMPLETED`, um título carregado no cartão |
| 2 | Passageiro repete a compra com a mesma chave | Mesma compra devolvida, nenhuma compra nova |
| 3 | Mesma chave com outro cartão ou título | Pedido rejeitado (`422`) |
| 4 | Pagamento recusado | Compra `PAYMENT_DECLINED`, nenhum carregamento |
| 5 | Confirmação de pagamento duplicada | Um único carregamento e um único título |
| 6 | Recusa chega depois da confirmação | Evento ignorado, estado da compra mantido |
| 7 | Sistema de cartões falha temporariamente | Novas tentativas até concluir |
| 8 | Falhas esgotam as tentativas | Carregamento `FAILED`, visível para o suporte |
| 9 | Suporte reprocessa um carregamento | Registro de auditoria e nova tentativa |
| 10 | Cartão bloqueado | Carregamento falha sem novas tentativas |
