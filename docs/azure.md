# Ambiente na Azure

Como criar o TransitFlow na sua assinatura da Azure, fazer uma compra, investigá-la e remover tudo. O ambiente usa as imagens publicadas no GHCR; nada é compilado. Decisões e limitações em [ADR 0012](adr/0012-azure-container-apps-com-terraform.md).

> **Estado:** a configuração é validada a cada commit sem credenciais (formato, lint, varredura de segurança e testes com o provedor simulado, que conferem o que é público, as imagens, os endereços entre serviços e os segredos). Ela ainda não foi aplicada numa assinatura: comportamentos que só a Azure mostra, como tempo de criação e custo real, não foram medidos.

## O que é criado

Tudo fica dentro de um grupo de recursos (padrão `transitflow-demo`):

| Recurso | Configuração |
|---|---|
| Rede virtual `10.40.0.0/16` | sub-rede do Container Apps e sub-rede delegada do PostgreSQL |
| Ambiente do Container Apps | perfil Consumption, integrado à rede |
| 7 Container Apps, 1 réplica cada | `portal`, `keycloak` e `payment-simulator` públicos (HTTPS); `api`, `loading-processor`, `rabbitmq` e `otel-collector` só internos |
| PostgreSQL Flexible Server 17 | `B_Standard_B1ms`, 32 GB, backups de 7 dias, sem acesso público, bancos `transitflow` e `keycloak` |
| Log Analytics + Application Insights | logs dos contêineres; traces, logs e métricas da aplicação (cota de 1 GB/dia) |

Fora dele, criados uma vez pelo `bootstrap.sh`: o grupo `transitflow-tfstate`, com o storage account do estado do Terraform, e (opcional) a identidade do GitHub Actions.

### Custo

O ambiente cobra enquanto existe: crie, demonstre e remova. Com preços de tabela em dólar, sem a cota mensal gratuita do Container Apps, a ordem de grandeza é **US$ 0,40 por hora (cerca de US$ 10 por dia)**. A maior parte vem dos contêineres ativos (3,25 vCPU e 6,5 GiB no total); o resto, do PostgreSQL e da ingestão de logs. Preços variam por região e mudam com o tempo: confira na [calculadora da Azure](https://azure.microsoft.com/pricing/calculator/) antes de criar.

## Pré-requisitos

- Assinatura da Azure em que você seja **Owner** (o script de preparação atribui papéis).
- [Azure CLI](https://learn.microsoft.com/cli/azure/install-azure-cli), [Terraform](https://developer.hashicorp.com/terraform/install) 1.10 ou mais novo e Python 3.
- Bash para o `bootstrap.sh` (no Windows, Git Bash ou WSL).

## 1. Preparar a assinatura (uma vez)

```bash
az login
cd infra/azure
./bootstrap.sh
```

O script registra os provedores de recursos, cria os dois grupos, o storage account do estado (sem chaves de acesso, com versionamento) e grava `backend.hcl`. Outra região: `LOCATION=northeurope ./bootstrap.sh`.

## 2. Criar o ambiente

```bash
export ARM_SUBSCRIPTION_ID="$(az account show --query id -o tsv)"
terraform init -backend-config=backend.hcl
terraform apply -var transitflow_version=0.11.0
```

O Terraform usa o login do Azure CLI. O PostgreSQL e o ambiente com rede própria são as etapas mais demoradas; depois do `apply`, o Keycloak ainda precisa de alguns minutos na primeira subida.

```bash
terraform output portal_url
terraform output -raw demo_password   # senha de ana, bruno, carla e diego neste ambiente
```

Para ver as novas tentativas de carregamento, crie com falhas simuladas: `-var card_system_failure_rate=0.6`.

## 3. Usar

Abra o endereço de `portal_url` e entre com `ana` (passageira) ou `carla` (suporte) e a senha de `demo_password`. O fluxo é o mesmo do ambiente local.

Pela linha de comando, a mesma compra do script de demonstração, agora pelo portal na Azure:

```bash
cd ../..
KEYCLOAK_URL="$(terraform -chdir=infra/azure output -raw keycloak_url)" \
TRANSITFLOW_DEMO_PASSWORD="$(terraform -chdir=infra/azure output -raw demo_password)" \
PAYMENT_SIMULATOR_SECRET="$(terraform -chdir=infra/azure output -raw payment_simulator_secret)" \
python scripts/demo.py --base-url "$(terraform -chdir=infra/azure output -raw portal_url)" --duplicate-callback
```

## 4. Investigar uma compra

Traces, logs e métricas chegam ao Application Insights (`transitflow-insights`) pelo coletor OpenTelemetry. No portal da Azure, em **Application Insights → Logs**:

```kusto
// Tudo o que aconteceu com uma compra, em ordem
let compra = "<id da compra>";
union requests, dependencies, traces
| where tostring(customDimensions["transitflow.purchase_id"]) == compra
     or tostring(customDimensions["purchase_id"]) == compra
| project timestamp, cloud_RoleName, itemType, name, message, duration, operation_Id
| order by timestamp asc
```

```kusto
// Tentativas de carregamento por desfecho, a cada 5 minutos
customMetrics
| where name == "transitflow_loading_attempts_total"
| extend desfecho = tostring(customDimensions["outcome"])
| summarize tentativas = max(value) - min(value) by desfecho, bin(timestamp, 5m)
```

O **Mapa de aplicativos** mostra API, processador e dependências (PostgreSQL, RabbitMQ) a partir dos mesmos traces.

## 5. Remover

```bash
cd infra/azure
terraform destroy
```

Remove tudo o que foi criado no passo 2; o grupo `transitflow-demo` fica vazio (sem custo). Para não deixar nada da preparação:

```bash
az group delete --name transitflow-demo
az group delete --name transitflow-tfstate     # apaga também o estado do Terraform
az ad app delete --id "$(az ad app list --display-name transitflow-github --query '[0].appId' -o tsv)"   # se criou
```

## Pelo GitHub Actions

O workflow [azure](../.github/workflows/azure.yml) faz os passos 2, 3 e 5 sem credenciais guardadas no repositório (federação OIDC).

1. Prepare a assinatura informando o repositório: `GITHUB_REPO=<dono>/transitflow ./bootstrap.sh`. O script cria a identidade `transitflow-github`, com `Contributor` só no grupo do ambiente, e imprime os comandos `gh variable set` com as seis variáveis do repositório.
2. Crie o environment `azure` no repositório (**Settings → Environments**). Exigir aprovação nele é recomendado: cada `apply` cria recursos pagos.
3. Dispare:

```bash
gh workflow run azure.yml -f action=apply -f version=0.11.0
gh workflow run azure.yml -f action=destroy
```

O `apply` confere que as imagens da versão existem, aplica o plano, espera o ambiente responder e executa a compra de ponta a ponta contra ele. O resumo da execução mostra os endereços.

## Problemas comuns

| Sintoma | Causa provável |
|---|---|
| `LocationIsOfferRestricted` ao criar o PostgreSQL | A assinatura não pode criar esse SKU na região. Use outra região no `bootstrap.sh` (o grupo de recursos define a região do ambiente). |
| Portal abre, mas o login falha com `Invalid parameter: redirect_uri` | O Keycloak ainda está importando o realm na primeira subida; aguarde alguns minutos. |
| `AuthorizationFailed` no `terraform init` | O papel no storage account do estado ainda não propagou; tente de novo em alguns minutos. |
| Compra fica em `PAID` sem carregar | Veja os logs do processador: `az containerapp logs show -n loading-processor -g transitflow-demo`. |
