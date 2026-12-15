# 0001 - API como monólito modular

**Estado:** Aceita

## Contexto

O projeto precisa demonstrar processamento assíncrono entre componentes, mas a maior parte das regras (cartões, catálogo, compras, pagamentos) compartilha transações. Começar com vários serviços traria rede, versionamento de contratos e consistência eventual em lugares onde não há necessidade.

## Decisão

Uma única aplicação Spring Boot (`apps/api`) dividida em pacotes por módulo de negócio. Cada módulo tem seu repositório SQL e expõe só o que outros módulos precisam.

Um módulo vira serviço próprio quando houver motivo registrado: escala diferente, ciclo de deploy diferente ou isolamento de falhas.

## Alternativas consideradas

- **Microsserviços desde o início:** mais componentes para demonstrar, mas a complexidade viria antes do problema que ela resolve.
- **Spring Modulith:** reforça os limites com testes de arquitetura. Pode entrar depois; por enquanto os limites são simples o bastante para revisão manual.

## Consequências

- Uma transação cobre a confirmação do pagamento, a criação do carregamento e o evento da outbox.
- O processador de carregamentos já é escrito como consumidor de eventos, para ser extraído na fase 5 sem reescrever a lógica.
