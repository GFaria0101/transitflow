# 0009 - Portal como SPA com PKCE e pagamento em página do provedor

**Estado:** Aceita

## Contexto

A fase 7 precisa demonstrar o fluxo sem Postman: o passageiro entra, emite um cartão, compra, paga e acompanha o carregamento; o suporte vê as falhas e reprocessa. A API já é um resource server que aceita tokens do Keycloak ([ADR 0008](0008-keycloak-e-autorizacao.md)).

## Decisão

- **SPA em React + TypeScript (Vite)**, servida por nginx. O nginx também encaminha `/api` para a API: navegador e API ficam na mesma origem, sem CORS.
- **Login com Authorization Code + PKCE** pelo cliente público `transitflow-portal` (`oidc-client-ts`). Tokens ficam no `sessionStorage` da aba e são renovados com o refresh token.
- **A tela não decide permissões.** O portal lê os perfis do token só para montar o menu; quem autoriza é a API. Recurso de outra pessoa chega como `404` e o portal mostra "não encontrado".
- **A `Idempotency-Key` nasce no navegador**, na primeira tentativa de compra, e é reaproveitada se o passageiro tentar de novo depois de falha de rede ou do servidor. Trocar de produto gera outra chave, porque é outro pedido.
- **Pagamento em página hospedada pelo provedor (simulado).** O portal redireciona para o simulador, que mostra valor e referência; o passageiro confirma ou recusa; o simulador envia o callback autenticado à API e devolve o passageiro ao portal. O retorno do navegador não carrega o resultado: a página da compra consulta a API até um estado final.
- **O simulador só redireciona para origens permitidas** (`ALLOWED_RETURN_ORIGINS`), para não virar um redirecionamento aberto.

## Testes

- Componentes com Vitest e Testing Library, com a API falsa: repetição com a mesma chave, troca de produto, acompanhamento até o estado final, `404` e reprocessamento com motivo.
- Simulador com `unittest` contra um Keycloak e uma API falsos: callback autenticado, um `eventId` por pagamento, retorno restrito e erro da API.
- Playwright no CI contra o ambiente do Docker Compose, com o login real do Keycloak: compra paga, compra recusada, cartão de outra pessoa e perfil de suporte.

## Alternativas consideradas

- **BFF (backend for frontend) com sessão em cookie:** tokens nunca chegam ao JavaScript, que é a recomendação atual para aplicações sensíveis. Custa mais um serviço com estado. Com um portal de demonstração, sem dados reais, a SPA com PKCE é suficiente; o BFF fica registrado como evolução se o portal virar produto.
- **Next.js:** renderização no servidor não traz ganho para telas autenticadas e simples.
- **Confirmar o pagamento dentro do portal:** exigiria dar ao passageiro um perfil que confirma pagamentos. A página do provedor mantém a separação de papéis da fase 6.

## Consequências

- Um script injetado no portal (XSS) leria o token da aba. Mitigações: React escapa o conteúdo, não há HTML vindo da API e os tokens duram 5 minutos.
- O portal depende de JavaScript; não há versão sem script.
- O simulador aceita qualquer referência válida; não confere valor nem titular, como um provedor real faria.
