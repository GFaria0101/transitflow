# Testes do Terraform sem Azure: o provedor azurerm é simulado e o plano inteiro é aplicado em
# memória. Verificam a lógica da configuração (o que é público, quem fala com quem, quais imagens e
# segredos), não o comportamento da nuvem.
#
#   terraform init -backend=false && terraform test

# Os ids simulados precisam ter o formato da Azure: o provedor os valida
mock_provider "azurerm" {
  mock_data "azurerm_resource_group" {
    defaults = {
      id       = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo"
      location = "westeurope"
    }
  }

  mock_resource "azurerm_virtual_network" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.Network/virtualNetworks/transitflow-vnet"
    }
  }

  mock_resource "azurerm_subnet" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.Network/virtualNetworks/transitflow-vnet/subnets/apps"
    }
  }

  mock_resource "azurerm_private_dns_zone" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.Network/privateDnsZones/transitflow.private.postgres.database.azure.com"
    }
  }

  mock_resource "azurerm_log_analytics_workspace" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.OperationalInsights/workspaces/transitflow-logs"
    }
  }

  mock_resource "azurerm_application_insights" {
    defaults = {
      id                = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.Insights/components/transitflow-insights"
      connection_string = "InstrumentationKey=00000000-0000-0000-0000-000000000000"
    }
  }

  mock_resource "azurerm_postgresql_flexible_server" {
    defaults = {
      id   = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.DBforPostgreSQL/flexibleServers/transitflow-abc123"
      fqdn = "transitflow-abc123.transitflow.private.postgres.database.azure.com"
    }
  }

  mock_resource "azurerm_container_app_environment" {
    defaults = {
      id             = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/transitflow-demo/providers/Microsoft.App/managedEnvironments/transitflow"
      default_domain = "exemplo.westeurope.azurecontainerapps.io"
    }
  }
}

variables {
  transitflow_version = "sha-abc1234"
}

run "so_portal_keycloak_e_simulador_sao_publicos" {
  command = apply

  assert {
    condition = alltrue([
      azurerm_container_app.portal.ingress[0].external_enabled,
      azurerm_container_app.keycloak.ingress[0].external_enabled,
      azurerm_container_app.payment_simulator.ingress[0].external_enabled,
    ])
    error_message = "Portal, Keycloak e simulador precisam de endereço público."
  }

  assert {
    condition = !anytrue([
      azurerm_container_app.api.ingress[0].external_enabled,
      azurerm_container_app.loading_processor.ingress[0].external_enabled,
      azurerm_container_app.rabbitmq.ingress[0].external_enabled,
      azurerm_container_app.otel_collector.ingress[0].external_enabled,
    ])
    error_message = "API, processador, RabbitMQ e coletor não podem ser públicos."
  }

  assert {
    condition     = azurerm_container_app.rabbitmq.ingress[0].transport == "tcp" && azurerm_container_app.rabbitmq.ingress[0].exposed_port == 5672
    error_message = "O RabbitMQ precisa de ingress TCP interno na porta AMQP."
  }

  assert {
    condition     = !azurerm_postgresql_flexible_server.main.public_network_access_enabled
    error_message = "O PostgreSQL não pode ter acesso público."
  }
}

run "aplicacoes_usam_as_imagens_da_versao" {
  command = apply

  assert {
    condition = alltrue([
      azurerm_container_app.api.template[0].container[0].image == "ghcr.io/gfaria0101/transitflow-api:sha-abc1234",
      azurerm_container_app.loading_processor.template[0].container[0].image == "ghcr.io/gfaria0101/transitflow-loading-processor:sha-abc1234",
      azurerm_container_app.portal.template[0].container[0].image == "ghcr.io/gfaria0101/transitflow-portal:sha-abc1234",
      azurerm_container_app.payment_simulator.template[0].container[0].image == "ghcr.io/gfaria0101/transitflow-payment-simulator:sha-abc1234",
    ])
    error_message = "Cada aplicação deve usar a imagem publicada da versão pedida."
  }
}

run "enderecos_entre_os_servicos" {
  command = apply

  assert {
    condition     = output.portal_url == "https://portal.exemplo.westeurope.azurecontainerapps.io"
    error_message = "Endereço do portal fora do domínio do ambiente."
  }

  # O portal entrega ao navegador o Keycloak e o simulador públicos, e encaminha /api pela rede interna
  assert {
    condition = (
      { for e in azurerm_container_app.portal.template[0].container[0].env : e.name => e.value } == {
        API_UPSTREAM         = "http://api"
        AUTH_AUTHORITY       = "https://keycloak.exemplo.westeurope.azurecontainerapps.io/realms/transitflow"
        AUTH_CLIENT_ID       = "transitflow-portal"
        PAYMENT_CHECKOUT_URL = "https://payment-simulator.exemplo.westeurope.azurecontainerapps.io/checkout"
      }
    )
    error_message = "Configuração do portal incoerente com os endereços do ambiente."
  }

  # O emissor que a API aceita é o mesmo endereço público em que o Keycloak se anuncia
  assert {
    condition = (
      { for e in azurerm_container_app.api.template[0].container[0].env : e.name => e.value if e.value != null }["AUTH_ISSUER"]
      == "${ { for e in azurerm_container_app.keycloak.template[0].container[0].env : e.name => e.value if e.value != null }["KC_HOSTNAME"]}/realms/transitflow"
    )
    error_message = "O emissor aceito pela API difere do endereço do Keycloak."
  }

  # O Keycloak libera o redirect do portal deste ambiente
  assert {
    condition = (
      { for e in azurerm_container_app.keycloak.template[0].container[0].env : e.name => e.value if e.value != null }["TRANSITFLOW_PORTAL_URL"]
      == output.portal_url
    )
    error_message = "O Keycloak não recebe o endereço do portal."
  }

  assert {
    condition = (
      { for e in azurerm_container_app.payment_simulator.template[0].container[0].env : e.name => e.value if e.value != null }["ALLOWED_RETURN_ORIGINS"]
      == output.portal_url
    )
    error_message = "O simulador precisa aceitar retorno só para o portal deste ambiente."
  }

  # API e processador no banco privado com TLS
  assert {
    condition = (
      { for e in azurerm_container_app.api.template[0].container[0].env : e.name => e.value if e.value != null }["DB_URL"]
      == "jdbc:postgresql://transitflow-abc123.transitflow.private.postgres.database.azure.com:5432/transitflow?sslmode=require"
    )
    error_message = "A API deve usar o servidor privado com sslmode=require."
  }
}

run "segredos_nao_sao_os_de_desenvolvimento" {
  command = apply

  # Valores sensíveis chegam como referência a segredo, nunca em texto na variável
  assert {
    condition = alltrue([
      for e in azurerm_container_app.keycloak.template[0].container[0].env :
      e.secret_name != null
      if contains(["KC_DB_PASSWORD", "KC_BOOTSTRAP_ADMIN_PASSWORD", "PAYMENT_SIMULATOR_SECRET", "TRANSITFLOW_DEMO_PASSWORD"], e.name)
    ])
    error_message = "Senhas do Keycloak precisam vir de segredos."
  }

  assert {
    condition = !contains(
      [random_password.payment_simulator.result, random_password.demo_users.result, random_password.postgres.result],
      "payment-simulator-dev-secret"
    ) && length(random_password.demo_users.result) >= 20
    error_message = "Segredos do ambiente devem ser gerados, não os de desenvolvimento."
  }

  # O simulador e o Keycloak compartilham o mesmo segredo gerado
  assert {
    condition = (
      [for s in azurerm_container_app.payment_simulator.secret : s.value if s.name == "client-secret"][0]
      == [for s in azurerm_container_app.keycloak.secret : s.value if s.name == "payment-simulator-secret"][0]
    )
    error_message = "Simulador e Keycloak com segredos diferentes: os callbacks seriam recusados."
  }

  # O realm é o mesmo arquivo testado no ambiente local
  assert {
    condition     = [for s in azurerm_container_app.keycloak.secret : s.value if s.name == "realm"][0] == file("${path.module}/../keycloak/transitflow-realm.json")
    error_message = "O realm na Azure deve ser o arquivo do repositório."
  }
}

run "taxa_de_falhas_fora_do_intervalo" {
  command = plan

  variables {
    card_system_failure_rate = 1.5
  }

  expect_failures = [var.card_system_failure_rate]
}
