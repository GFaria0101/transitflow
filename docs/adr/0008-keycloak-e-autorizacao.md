# 0008 - Keycloak e autorização na API

**Estado:** Aceita

## Contexto

Até a fase 5 qualquer cliente consultava qualquer cartão, criava usuários e confirmava pagamentos. O sistema tem quatro atores com permissões diferentes: passageiro, suporte, administrador e o provedor de pagamentos (um sistema, não uma pessoa).

## Decisão

- **Keycloak** como provedor de identidade, realm `transitflow`, versionado em `infra/keycloak/transitflow-realm.json` e importado na subida.
- **Perfis do realm:** `passenger`, `support`, `admin`, `payment-provider`. O provedor de pagamentos usa *client credentials* (conta de serviço do cliente `payment-simulator`); o portal da fase 7 usa Authorization Code com PKCE.
- **A API é um resource server sem estado.** Valida assinatura (JWKS), expiração, emissor exato e audiência `transitflow-api`. Um token emitido para outro cliente ou outra API é recusado com `401`.
- **Emissor fixo** (`KC_HOSTNAME`): o token tem o mesmo `iss` seja pedido pelo host ou por outro contêiner. A API busca as chaves por um endereço interno (`jwk-set-uri`) e confere o emissor separadamente.
- **Duas camadas de autorização:**
  1. **Perfil por rota**, centralizado em `SecurityConfig` (o que não está listado é negado).
  2. **Dono do recurso** nos serviços: o passageiro só vê os próprios cartões e compras; o suporte vê todos, mas não compra com o cartão de outra pessoa.
- **Recurso de outra pessoa responde `404`, não `403`**, para não revelar quais identificadores existem.
- **Usuário criado no primeiro acesso**, com o `sub` do token como `external_id`. Não há mais cadastro pela API.
- **Ator da auditoria** é o `preferred_username` do token, não um cabeçalho informado pelo cliente.
- **Chave de idempotência por comprador** (migração `V3`): `unique (buyer_id, idempotency_key)`. Duas pessoas podem gerar a mesma chave sem conflito, e o `422` de reutilização não revela compras de outra pessoa.

## Testes

- Os testes da API não sobem o Keycloak. Eles assinam tokens com uma chave gerada no próprio teste e trocam só a origem das chaves; as regras de validação (emissor, audiência, expiração) são as mesmas de produção (`SecurityConfig.tokenValidator`). `AuthorizationIT` cobre token ausente, audiência errada, emissor errado, expirado, assinado por outra chave, acesso cruzado entre passageiros e perfis em rotas erradas.
- O teste ponta a ponta do CI usa o Keycloak real: login por senha, token do simulador por client credentials e a verificação de que outro passageiro recebe `404`.

## Alternativas consideradas

- **Validar o token no Kong (gateway):** centraliza, mas a regra de dono do recurso continuaria na API. Pode entrar como camada adicional (limites de requisição) na evolução opcional.
- **Opaque tokens com introspecção:** revogação imediata, mas uma chamada ao Keycloak por requisição.
- **Perfis por cliente (client roles):** mais granulares; desnecessário com uma única API.
- **Testcontainers com Keycloak em todos os testes:** mais realista e bem mais lento; o realismo fica no teste ponta a ponta.

## Consequências

- O cliente `transitflow-cli` aceita *password grant* para os scripts locais. Esse fluxo não segue as recomendações atuais do OAuth e não deve existir fora do desenvolvimento.
- Usuários, senhas e o segredo do simulador no arquivo do realm são fictícios e só servem para o ambiente local e o CI.
- Um token continua válido até expirar (5 minutos) mesmo se o usuário for desativado no Keycloak.
