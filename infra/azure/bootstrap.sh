#!/usr/bin/env bash
# Prepara uma assinatura da Azure para o Terraform. Roda uma vez, com `az login` feito por alguém com
# permissão de Owner na assinatura. Pode ser executado de novo: o que já existe é mantido.
#
#   ./bootstrap.sh                              # para aplicar o Terraform da sua máquina
#   GITHUB_REPO=dono/transitflow ./bootstrap.sh # também prepara o deploy pelo GitHub Actions
#
# Cria:
#   - o grupo de recursos do ambiente (o Terraform só trabalha dentro dele)
#   - um storage account privado para o estado do Terraform, com versionamento, e o backend.hcl
#   - com GITHUB_REPO: uma identidade sem segredo (federação OIDC) que só o environment "azure" do
#     repositório pode usar, com Contributor apenas no grupo do ambiente
set -euo pipefail

LOCATION="${LOCATION:-westeurope}"
RESOURCE_GROUP="${RESOURCE_GROUP:-transitflow-demo}"
STATE_RESOURCE_GROUP="${STATE_RESOURCE_GROUP:-transitflow-tfstate}"
GITHUB_REPO="${GITHUB_REPO:-}"

cd "$(dirname "$0")"

subscription="$(az account show --query id -o tsv)"
tenant="$(az account show --query tenantId -o tsv)"
echo "Assinatura $subscription, região $LOCATION"

echo "== Provedores de recursos"
for namespace in Microsoft.App Microsoft.DBforPostgreSQL Microsoft.Network \
  Microsoft.OperationalInsights Microsoft.Insights Microsoft.Storage; do
  az provider register --namespace "$namespace" --wait --only-show-errors
done

echo "== Grupos de recursos"
az group create --name "$RESOURCE_GROUP" --location "$LOCATION" --tags project=transitflow -o none
az group create --name "$STATE_RESOURCE_GROUP" --location "$LOCATION" --tags project=transitflow -o none

echo "== Estado do Terraform"
# Nome global e estável por assinatura, para o script poder ser repetido
account="tfstate$(printf '%s' "$subscription" | tr -d '-' | cut -c1-12)"
az storage account create --name "$account" --resource-group "$STATE_RESOURCE_GROUP" \
  --location "$LOCATION" --sku Standard_LRS --kind StorageV2 --min-tls-version TLS1_2 \
  --allow-blob-public-access false --allow-shared-key-access false -o none --only-show-errors
az storage account blob-service-properties update --account-name "$account" \
  --resource-group "$STATE_RESOURCE_GROUP" --enable-versioning true -o none
account_id="$(az storage account show --name "$account" --resource-group "$STATE_RESOURCE_GROUP" --query id -o tsv)"

# Sem chaves de acesso: quem lê e grava o estado precisa de papel no storage account
me="$(az ad signed-in-user show --query id -o tsv)"
az role assignment create --assignee-object-id "$me" --assignee-principal-type User \
  --role "Storage Blob Data Contributor" --scope "$account_id" -o none --only-show-errors

# A atribuição de papel leva alguns minutos para valer
for attempt in $(seq 1 20); do
  if az storage container create --name tfstate --account-name "$account" --auth-mode login -o none --only-show-errors 2>/dev/null; then
    break
  fi
  [ "$attempt" -eq 20 ] && { echo "Não foi possível criar o contêiner do estado." >&2; exit 1; }
  sleep 15
done

cat > backend.hcl <<EOF
resource_group_name  = "$STATE_RESOURCE_GROUP"
storage_account_name = "$account"
container_name       = "tfstate"
key                  = "transitflow.tfstate"
use_azuread_auth     = true
EOF
echo "backend.hcl gravado"

if [ -n "$GITHUB_REPO" ]; then
  echo "== Identidade do GitHub Actions ($GITHUB_REPO, environment azure)"
  app_id="$(az ad app list --display-name transitflow-github --query '[0].appId' -o tsv)"
  if [ -z "$app_id" ]; then
    app_id="$(az ad app create --display-name transitflow-github --query appId -o tsv)"
  fi
  sp_id="$(az ad sp show --id "$app_id" --query id -o tsv 2>/dev/null || az ad sp create --id "$app_id" --query id -o tsv)"

  existing="$(az ad app federated-credential list --id "$app_id" --query "[?name=='github-azure'].name" -o tsv)"
  if [ -z "$existing" ]; then
    az ad app federated-credential create --id "$app_id" -o none --parameters "{
      \"name\": \"github-azure\",
      \"issuer\": \"https://token.actions.githubusercontent.com\",
      \"subject\": \"repo:$GITHUB_REPO:environment:azure\",
      \"audiences\": [\"api://AzureADTokenExchange\"]
    }"
  fi

  rg_id="$(az group show --name "$RESOURCE_GROUP" --query id -o tsv)"
  az role assignment create --assignee-object-id "$sp_id" --assignee-principal-type ServicePrincipal \
    --role Contributor --scope "$rg_id" -o none --only-show-errors
  az role assignment create --assignee-object-id "$sp_id" --assignee-principal-type ServicePrincipal \
    --role "Storage Blob Data Contributor" --scope "$account_id" -o none --only-show-errors

  cat <<EOF

Variáveis do repositório (não são segredos):
  gh variable set AZURE_CLIENT_ID --body "$app_id" --repo "$GITHUB_REPO"
  gh variable set AZURE_TENANT_ID --body "$tenant" --repo "$GITHUB_REPO"
  gh variable set AZURE_SUBSCRIPTION_ID --body "$subscription" --repo "$GITHUB_REPO"
  gh variable set AZURE_RESOURCE_GROUP --body "$RESOURCE_GROUP" --repo "$GITHUB_REPO"
  gh variable set TFSTATE_RESOURCE_GROUP --body "$STATE_RESOURCE_GROUP" --repo "$GITHUB_REPO"
  gh variable set TFSTATE_STORAGE_ACCOUNT --body "$account" --repo "$GITHUB_REPO"
EOF
fi

cat <<EOF

Próximos passos:
  export ARM_SUBSCRIPTION_ID=$subscription
  terraform init -backend-config=backend.hcl
  terraform apply -var resource_group_name=$RESOURCE_GROUP
EOF
