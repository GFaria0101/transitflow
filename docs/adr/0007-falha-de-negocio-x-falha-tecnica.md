# 0007 - Falha de negócio no banco, falha técnica na DLQ

**Estado:** Aceita

## Contexto

Há dois tipos de falha no processamento de um carregamento:

1. **De negócio/integração:** o sistema de cartões está indisponível ou o cartão está bloqueado. São esperadas, o suporte precisa vê-las e pode decidir reprocessar.
2. **Técnicas:** mensagem malformada, carregamento inexistente, erro de programação. Tentar de novo dificilmente resolve, e a mensagem não pode travar a fila.

## Decisão

- **Falhas de negócio** são tratadas pelo processador e gravadas no banco: `RETRY_SCHEDULED` com `next_attempt_at` (backoff exponencial com teto) e, ao atingir o limite, `FAILED`. A mensagem é confirmada (ack) normalmente. Novas tentativas e reprocessamentos do suporte são executados por um agendador no processador.
- **Falhas técnicas** sobem como exceção do listener: 3 tentativas em memória (500 ms, ×2) e, depois, rejeição sem reenfileirar, que envia a mensagem para `loading.requested.dlq`. A transação é desfeita, então o `eventId` não fica marcado como processado e a mensagem pode ser reenviada depois da correção.

## Alternativas consideradas

- **Tudo via broker** (filas de espera com TTL ou plugin de mensagens atrasadas): o estado da tentativa ficaria espalhado em mensagens, invisível para a API de suporte e perdido se a fila fosse apagada.
- **Tudo no banco:** a DLQ do broker é o lugar natural para mensagens que nem chegam a ser entendidas.

## Consequências

- O suporte acompanha falhas de negócio pela API (`/api/v1/support/loadings`) e falhas técnicas pela DLQ (painel do RabbitMQ, por enquanto).
- Falta uma ferramenta para inspecionar e reenviar mensagens da DLQ com auditoria.
