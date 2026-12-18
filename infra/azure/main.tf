data "azurerm_resource_group" "main" {
  name = var.resource_group_name
}

locals {
  location = data.azurerm_resource_group.main.location
  # Container Apps do mesmo ambiente se chamam pelo nome (http://api); os públicos ficam em
  # https://<nome>.<domínio do ambiente>
  domain        = azurerm_container_app_environment.main.default_domain
  portal_url    = "https://portal.${local.domain}"
  keycloak_url  = "https://keycloak.${local.domain}"
  simulator_url = "https://payment-simulator.${local.domain}"
  realm_url     = "${local.keycloak_url}/realms/transitflow"
}

# Nomes globais (PostgreSQL) precisam de um sufixo único
resource "random_string" "suffix" {
  length  = 6
  special = false
  upper   = false
}

# Segredos gerados aqui e entregues aos contêineres como segredos do Container Apps. Ficam no estado
# do Terraform, que está num storage account privado e criptografado.
resource "random_password" "postgres" {
  length  = 32
  special = false
}

resource "random_password" "rabbitmq" {
  length  = 32
  special = false
}

resource "random_password" "keycloak_admin" {
  length  = 24
  special = false
}

resource "random_password" "payment_simulator" {
  length  = 40
  special = false
}

resource "random_password" "demo_users" {
  length  = 20
  special = false
}

# --- Observabilidade -------------------------------------------------------------------------------

resource "azurerm_log_analytics_workspace" "main" {
  name                = "transitflow-logs"
  resource_group_name = data.azurerm_resource_group.main.name
  location            = local.location
  sku                 = "PerGB2018"
  retention_in_days   = 30
  daily_quota_gb      = 1 # teto de gasto da demonstração
  tags                = var.tags
}

resource "azurerm_application_insights" "main" {
  name                = "transitflow-insights"
  resource_group_name = data.azurerm_resource_group.main.name
  location            = local.location
  workspace_id        = azurerm_log_analytics_workspace.main.id
  application_type    = "java"
  tags                = var.tags
}

# --- Rede ------------------------------------------------------------------------------------------

resource "azurerm_virtual_network" "main" {
  name                = "transitflow-vnet"
  resource_group_name = data.azurerm_resource_group.main.name
  location            = local.location
  address_space       = ["10.40.0.0/16"]
  tags                = var.tags
}

# Ambiente do Container Apps com perfis de carga: sub-rede de pelo menos /27, delegada
resource "azurerm_subnet" "apps" {
  name                 = "apps"
  resource_group_name  = data.azurerm_resource_group.main.name
  virtual_network_name = azurerm_virtual_network.main.name
  address_prefixes     = ["10.40.0.0/23"]

  delegation {
    name = "container-apps"
    service_delegation {
      name    = "Microsoft.App/environments"
      actions = ["Microsoft.Network/virtualNetworks/subnets/join/action"]
    }
  }
}

resource "azurerm_subnet" "postgres" {
  name                 = "postgres"
  resource_group_name  = data.azurerm_resource_group.main.name
  virtual_network_name = azurerm_virtual_network.main.name
  address_prefixes     = ["10.40.2.0/28"]

  delegation {
    name = "postgres"
    service_delegation {
      name    = "Microsoft.DBforPostgreSQL/flexibleServers"
      actions = ["Microsoft.Network/virtualNetworks/subnets/join/action"]
    }
  }
}

resource "azurerm_private_dns_zone" "postgres" {
  name                = "transitflow.private.postgres.database.azure.com"
  resource_group_name = data.azurerm_resource_group.main.name
  tags                = var.tags
}

resource "azurerm_private_dns_zone_virtual_network_link" "postgres" {
  name                = "transitflow-vnet"
  private_dns_zone_id = azurerm_private_dns_zone.postgres.id
  virtual_network_id  = azurerm_virtual_network.main.id
  tags                = var.tags
}

# --- PostgreSQL ------------------------------------------------------------------------------------

# Sem acesso público: só a rede virtual chega ao banco
resource "azurerm_postgresql_flexible_server" "main" {
  name                          = "transitflow-${random_string.suffix.result}"
  resource_group_name           = data.azurerm_resource_group.main.name
  location                      = local.location
  version                       = "17"
  sku_name                      = var.postgres_sku
  storage_mb                    = 32768
  backup_retention_days         = 7
  delegated_subnet_id           = azurerm_subnet.postgres.id
  private_dns_zone_id           = azurerm_private_dns_zone.postgres.id
  public_network_access_enabled = false
  administrator_login           = "transitflow"
  administrator_password        = random_password.postgres.result
  tags                          = var.tags

  depends_on = [azurerm_private_dns_zone_virtual_network_link.postgres]

  lifecycle {
    # A Azure escolhe a zona na criação; mudá-la depois exigiria recriar o servidor
    ignore_changes = [zone]
  }
}

# Conexões e checkpoints no log do servidor; limite para tentativas repetidas de login com falha
resource "azurerm_postgresql_flexible_server_configuration" "logging" {
  for_each = {
    log_connections              = "on"
    log_checkpoints              = "on"
    "connection_throttle.enable" = "on"
  }
  name      = each.key
  server_id = azurerm_postgresql_flexible_server.main.id
  value     = each.value
}

resource "azurerm_postgresql_flexible_server_database" "transitflow" {
  name      = "transitflow"
  server_id = azurerm_postgresql_flexible_server.main.id
  charset   = "UTF8"
  collation = "en_US.utf8"
}

resource "azurerm_postgresql_flexible_server_database" "keycloak" {
  name      = "keycloak"
  server_id = azurerm_postgresql_flexible_server.main.id
  charset   = "UTF8"
  collation = "en_US.utf8"
}

# --- Ambiente do Container Apps -------------------------------------------------------------------

resource "azurerm_container_app_environment" "main" {
  name                       = "transitflow"
  resource_group_name        = data.azurerm_resource_group.main.name
  location                   = local.location
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  infrastructure_subnet_id   = azurerm_subnet.apps.id
  tags                       = var.tags

  workload_profile {
    name                  = "Consumption"
    workload_profile_type = "Consumption"
  }
}
