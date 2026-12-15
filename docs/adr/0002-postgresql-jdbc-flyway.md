# 0002 - PostgreSQL com SQL explícito e Flyway

**Estado:** Aceita

## Contexto

As garantias centrais do projeto (sem compra duplicada, sem título duplicado, um consumidor por linha) dependem de recursos específicos do banco: `INSERT ... ON CONFLICT`, `SELECT ... FOR UPDATE SKIP LOCKED`, índices parciais e `CHECK`.

## Decisão

- PostgreSQL como banco transacional.
- Acesso com `JdbcClient` do Spring e SQL escrito à mão, em vez de JPA/Hibernate.
- Esquema versionado com Flyway; migrações nunca são editadas depois de publicadas.
- Testes de integração com Testcontainers contra um PostgreSQL real, não H2.

## Alternativas consideradas

- **JPA/Hibernate:** menos código para CRUD, mas esconde o SQL que é justamente o assunto do projeto, e `ON CONFLICT`/`SKIP LOCKED` exigiriam consultas nativas de qualquer forma.
- **jOOQ:** SQL tipado, boa opção; adiciona geração de código. Pode ser reavaliado se o número de consultas crescer.
- **Liquibase:** equivalente ao Flyway; Flyway foi escolhido pela simplicidade das migrações em SQL puro.

## Consequências

- Mapeamento manual de linhas para records.
- As consultas podem ser analisadas diretamente com `EXPLAIN ANALYZE` nos experimentos de desempenho.
