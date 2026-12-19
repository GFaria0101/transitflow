# 006 - Atualização e rollback de versão com dados e eventos em andamento

**Data:** 2026-12-19 · **Ambiente:** Windows 11, Docker 29.10.1, Docker Compose do repositório; versão anterior `0.8.0` (imagens do GHCR), versão nova construída da `main` · **Carga:** 4 compras

## Hipótese

Uma release com defeito pode ser revertida trocando só a versão das imagens, sem restaurar o banco. Para isso:

- a versão anterior precisa subir sobre o esquema já migrado pela nova;
- precisa ler as compras feitas pela nova;
- precisa publicar os eventos que a nova gravou na outbox e não chegou a enviar.

Entre a 0.8.0 e a versão atual há uma migração: a V4 (fase 9) acrescenta `outbox_event.trace_parent`, uma coluna que aceita nulo. O Flyway, por padrão, ignora migrações aplicadas que a aplicação não conhece e que são mais novas que as dela (`ignoreMigrationPatterns = *:future`).

## Procedimento

```bash
python scripts/confiabilidade/rollback.py --anterior 0.8.0 --nova main
```

[`rollback.py`](../../scripts/confiabilidade/rollback.py) recria o ambiente do zero e:

1. Sobe a 0.8.0 e faz uma compra.
2. **Atualiza** para a versão nova: troca a versão das quatro aplicações, e a API aplica a V4. Faz outra compra.
3. Para o RabbitMQ e faz uma compra paga. O evento fica na outbox, gravado pela versão nova e com `trace_parent` preenchido.
4. **Rollback** para a 0.8.0. O RabbitMQ volta junto, como dependência da API.
5. Confere que o evento preso foi publicado depois de a API 0.8.0 iniciar (horário de `published_at` × início do contêiner), ou seja, pela versão anterior.
6. Faz uma compra depois do rollback e confere as quatro: compra, carregamento e um título cada.

A aplicação roda com a configuração de produção (`SPRING_PROFILES_ACTIVE` vazio), sem os dados de demonstração do perfil `local` (ver abaixo).

## Resultado

| etapa | resultado |
|---|---|
| 0.8.0 no ar | esquema 3, 66 s (ambiente do zero, com download das imagens) |
| atualização | 32 s; esquema 4 |
| evento preso | 1 evento na outbox com `trace_parent` |
| rollback para 0.8.0 | 34 s; a 0.8.0 subiu sobre o esquema 4 |
| evento gravado pela nova publicado pela 0.8.0 | 0,4 s depois do rollback; `published_at` depois do início da API 0.8.0 |
| compras (anterior, nova, presa, depois do rollback) | 4 de 4 concluídas, um título cada |

### Defeito encontrado: dados de demonstração bloqueavam migrações no perfil local

A primeira execução, com o perfil `local` do docker compose, falhou já na **atualização**:

```text
Validate failed: Migrations have failed validation
Detected resolved migration not applied to database: 4.
To ignore this migration, set -ignoreMigrationPatterns='*:ignored'. To allow executing this migration, set -outOfOrder=true.
```

O perfil local carregava os dados de demonstração como a migração **V1000**. Num banco criado pela 0.8.0, o histórico era 1, 2, 3, 1000, e a V4 nova ficava "fora de ordem". Qualquer pessoa com um ambiente local da 0.8.0 que atualizasse para a 0.9.0 ou a 0.10.0 teria a API parada. A Azure e qualquer ambiente sem o perfil `local` não eram afetados.

O rollback no perfil local também não funcionaria: para a 0.8.0, que conhece a V1000, a V4 aplicada não é "futura" e sim "ausente", e a validação falha.

Correção:

- Os dados de demonstração viraram uma migração repetível ([`R__dev_demo_data.sql`](../../apps/api/src/main/resources/db/dev/R__dev_demo_data.sql)), idempotente. Ela roda depois das versionadas e não ocupa número de versão, então não bloqueia migrações futuras.
- O perfil `local` passou a usar `out-of-order: true`, para os bancos locais que já têm a V1000. Verificado: a API nova subiu sobre o banco da 0.8.0 que tinha falhado e aplicou a V4 e a repetível (histórico 1, 2, 3, 1000, 4, R).

Como as releases 0.8.0 a 0.10.0 já publicadas carregam a V1000, o exercício roda com a configuração de produção. A partir da 0.11.0 ele funciona também no perfil local.

## Evidência

```text
0.8.0 no ar                                              segundos=66.1, api=sha-5870ba2, esquema=3
atualizado para dev                                      segundos=32.2, api=dev, esquema=4
broker parado: compra paga com evento na outbox          outbox_pendente=1, trace_parent_gravado=t
rollback para 0.8.0, broker de volta                     segundos=34.0, api=sha-5870ba2, esquema=4
evento gravado pela versão nova publicado pela anterior  segundos_depois_do_rollback=0.4, publicado_depois_da_api_anterior_iniciar=True
estado final (anterior)                                  COMPLETED, carregamento COMPLETED, títulos 1
estado final (nova)                                      COMPLETED, carregamento COMPLETED, títulos 1
estado final (presa)                                     COMPLETED, carregamento COMPLETED, títulos 1
estado final (depois do rollback)                        COMPLETED, carregamento COMPLETED, títulos 1
```

## Conclusão

Hipótese confirmada na configuração de produção: o rollback é só a troca da versão das imagens, sem perder compras nem eventos, porque a V4 só acrescenta uma coluna que aceita nulo. O exercício também achou um defeito real no ambiente de desenvolvimento, que foi corrigido.

## Melhoria necessária

- Regra para migrações, conferida na revisão: cada release só pode acrescentar (colunas que aceitam nulo ou com valor padrão, tabelas novas). Remover ou renomear exige duas releases: a primeira para de usar, a segunda remove.
- O workflow [`confiabilidade.yml`](../../.github/workflows/confiabilidade.yml) repete este exercício toda semana entre a última release e a `main`. Uma migração que quebre o rollback aparece antes da release.
