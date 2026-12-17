# 0010 - Entrega com imagens construídas uma vez e promovidas

**Estado:** Aceita

## Contexto

Até a fase 7 o CI testava o código e o teste ponta a ponta reconstruía as imagens no próprio job. Nada era publicado: não havia como rodar uma versão sem compilar, nem garantia de que o que seria implantado era o que tinha sido testado. A fase 8 pede que uma alteração validada siga pelo pipeline até virar uma versão utilizável.

## Decisão

- **GitHub Actions e GitHub Container Registry (GHCR).** O repositório já está no GitHub; GitLab CI ou Jenkins fariam o mesmo com outra sintaxe, mas exigiriam espelhar o repositório ou manter um servidor.
- **Construir uma vez.** Cada commit na `main` gera as quatro imagens com a tag `sha-<commit>`. Depois disso nenhuma etapa recompila: as tags seguintes apontam para o mesmo digest (`docker buildx imagetools create`).
- **Promover só o que passou.** O teste ponta a ponta (Playwright e script de demonstração) roda com as imagens **baixadas do registro**, com `--no-build`. Só então a tag `main` passa a apontar para elas.
- **Release por tag `vX.Y.Z`.** O workflow aceita apenas commits da `main` cujo CI terminou com sucesso, cria as tags `X.Y.Z` e `X.Y` a partir de `sha-<commit>`, sobe o ambiente numa máquina limpa **sem o código das aplicações** (checkout parcial: Compose, realm e scripts) e executa a demonstração. Só depois move `latest` e cria a release no GitHub com os digests.
- **Varredura antes de publicar.** Trivy bloqueia a imagem com vulnerabilidade crítica que já tem correção. Vulnerabilidades sem correção não bloqueiam, para o pipeline não ficar parado por algo que não se resolve.
- **Rastreabilidade.** Cada imagem tem rótulos OCI (versão, commit, repositório), SBOM e atestado de proveniência. A API e o processador informam a versão em `/actuator/info`; o portal, no rodapé.
- **Dependências atualizadas pelo Dependabot**, agrupadas e mensais.

```mermaid
flowchart LR
  C[commit na main] --> T[testes<br/>Java, portal, simulador]
  C --> I[imagens sha-commit<br/>varredura, SBOM, proveniência]
  T --> E[ponta a ponta<br/>com as imagens publicadas]
  I --> E
  E --> M[tag main]
  V[tag vX.Y.Z] --> K{CI do commit<br/>passou?}
  K -->|sim| P[tags X.Y.Z e X.Y<br/>mesmo digest]
  P --> R[ambiente limpo<br/>sem código + demonstração]
  R --> L[latest + release]
```

## Alternativas consideradas

- **Recompilar na release:** mais simples, mas o artefato publicado não seria o testado; uma dependência atualizada no meio do caminho mudaria o resultado.
- **Versão semântica embutida na imagem:** exigiria recompilar ao criar a tag. A versão da release está no nome da tag e nas notas; a imagem informa o commit de origem.
- **Implantar em nuvem já nesta fase:** depende da infraestrutura da fase 10 (Terraform + Azure). O verificador da release faz o papel de ambiente de homologação até lá e será a base do passo de implantação.

## Consequências

- O teste ponta a ponta de pull requests ainda constrói as imagens localmente: forks não têm permissão para publicar no registro.
- O primeiro build de cada imagem baixa as dependências do zero; os seguintes usam o cache do GitHub Actions, o que também reduz a exposição a limites de requisição do Maven Central.
- Uma tag criada antes de o CI do commit terminar é recusada; basta recriá-la depois.
