# Keycloak (desenvolvimento)

`transitflow-realm.json` é importado na subida do contêiner (`start-dev --import-realm`). **Usuários, senhas e o segredo do cliente são fictícios e só servem para o ambiente local e o CI.** Em um ambiente real, o realm é criado sem usuários e o segredo vem de um cofre.

O arquivo tem marcadores com o valor local como padrão. Na Azure ([docs/azure.md](../../docs/azure.md)) o Terraform preenche cada um com um valor gerado, e as senhas acima não valem lá:

| Marcador | Uso |
|---|---|
| `TRANSITFLOW_PORTAL_URL` | endereço do portal (redirect e origem do cliente `transitflow-portal`) |
| `PAYMENT_SIMULATOR_SECRET` | segredo do cliente `payment-simulator` |
| `TRANSITFLOW_DEMO_PASSWORD` | senha dos usuários de demonstração |

| Usuário | Perfil |
|---|---|
| `ana`, `bruno` | `passenger` |
| `carla` | `support` |
| `diego` | `admin` |
| conta de serviço do cliente `payment-simulator` | `payment-provider` |

| Cliente | Tipo | Uso |
|---|---|---|
| `transitflow-portal` | público, Authorization Code + PKCE | portal web (`apps/portal`) |
| `transitflow-cli` | público, password grant | `scripts/demo.py` e testes locais; não existe fora do desenvolvimento |
| `payment-simulator` | confidencial, client credentials | callbacks do simulador de pagamentos |

Todos os clientes incluem `transitflow-api` no `aud` do token; a API recusa tokens sem essa audiência.

Painel: http://localhost:8180 (administrador `admin` / `admin`, também só local).
