# 007 - Perda do banco e restauração de backup

**Data:** 2026-12-19 · **Ambiente:** Windows 11, Docker 29.10.1 (WSL 2), Docker Compose do repositório (PostgreSQL 17) · **Carga:** banco com ~27 mil compras dos experimentos anteriores; 5 compras antes e 2 depois do backup

## Hipótese

Um backup lógico (`pg_dump`) restaurado num banco vazio devolve exatamente os dados do momento do backup. O que foi gravado depois do backup se perde (RPO = intervalo desde o último backup). A API e o processador voltam a funcionar sobre o banco restaurado sem intervenção manual, e nenhuma mensagem vai para a DLQ.

## Procedimento

```bash
python scripts/confiabilidade/backup_restore.py
```

[`backup_restore.py`](../../scripts/confiabilidade/backup_restore.py):

1. Faz 5 compras com `scripts/demo.py`.
2. Gera o backup: `pg_dump --format=custom`, salvo em `.resultados/transitflow.dump`.
3. Tira um "retrato" de 9 tabelas: quantidade de linhas e hash do conteúdo ordenado.
4. Faz mais 2 compras.
5. **Perde o banco:** para a API e o processador, remove o contêiner do PostgreSQL e o volume `pgdata`.
6. Sobe um PostgreSQL vazio e restaura com `pg_restore --exit-on-error`.
7. Compara o retrato restaurado com o do backup e confere se as 2 compras posteriores sumiram.
8. Sobe a API e o processador e faz uma compra completa. RTO = da perda até essa compra concluída.

## Resultado

| etapa | resultado |
|---|---|
| backup (`pg_dump`) | 5,5 s, 11,6 MB |
| restauração (`pg_restore`) | 1,3 s |
| tabelas idênticas ao backup | 9 de 9 (contagem e hash) |
| linhas restauradas | 26 938 compras, pagamentos, carregamentos e títulos; 53 876 eventos processados; 146 cartões |
| compras feitas depois do backup | 2 de 2 perdidas (RPO) |
| RTO (perda até compra concluída) | 67,7 s |
| DLQ | 0 |

A maior parte do RTO é subir os serviços (PostgreSQL vazio, depois API e processador com `--wait`) e completar a compra de verificação, não a restauração em si.

As 2 compras perdidas já tinham sido pagas no simulador. Depois da restauração, um callback atrasado para elas recebe `404 Pagamento não encontrado`: o provedor tem um pagamento confirmado que o TransitFlow não conhece mais.

## Evidência

```text
compras antes do backup                       quantidade=5
backup (pg_dump, formato custom)              segundos=5.5, tamanho_kb=11607
compras depois do backup                      quantidade=2
banco perdido: contêiner e volume removidos   volume=transitflow_pgdata
restauração (pg_restore)                      segundos=1.3
primeira compra concluída após a restauração  rto_segundos=67.7
tabelas idênticas ao backup                   9 de 9
compras feitas depois do backup               2 de 2 perdidas (RPO)
DLQ                                           0
```

O retrato de cada tabela (linhas e hash) fica em `.resultados/<data>-backup-restore.json`.

## Conclusão

Hipótese confirmada. O backup é consistente, a restauração é rápida para este volume e o sistema volta a vender sem intervenção manual. O que o exercício deixa claro é o custo do RPO: um backup lógico periódico perde as compras do intervalo, e algumas delas já foram cobradas.

## Melhoria necessária

- **Recuperação para um ponto no tempo (PITR)** em vez de só `pg_dump`: na Azure, o PostgreSQL Flexible já guarda backups com WAL (7 dias por padrão), reduzindo o RPO para minutos. Falta exercitar a restauração lá.
- **Conciliação com o provedor de pagamento:** listar os pagamentos confirmados no provedor que não existem no TransitFlow e reemitir ou estornar. Hoje isso seria manual.
- Rodar este exercício periodicamente: o workflow [`confiabilidade.yml`](../../.github/workflows/confiabilidade.yml) faz isso toda semana.
