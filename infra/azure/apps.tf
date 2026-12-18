# Uma Container App por componente, com as mesmas imagens testadas no CI. Todas com uma réplica:
# o relay da outbox e o agendador de novas tentativas suportam mais, mas a demonstração não precisa.

locals {
  db_host = azurerm_postgresql_flexible_server.main.fqdn

  # Variáveis comuns à API e ao processador
  java_env = {
    DB_URL                      = "jdbc:postgresql://${local.db_host}:5432/transitflow?sslmode=require"
    DB_USER                     = azurerm_postgresql_flexible_server.main.administrator_login
    RABBITMQ_HOST               = "rabbitmq"
    RABBITMQ_PORT               = "5672"
    RABBITMQ_USER               = "transitflow"
    OTEL_TRACES_EXPORTER        = "otlp"
    OTEL_LOGS_EXPORTER          = "otlp"
    OTEL_EXPORTER_OTLP_ENDPOINT = "http://otel-collector"
  }
  java_secret_env = {
    DB_PASSWORD       = "db-password"
    RABBITMQ_PASSWORD = "rabbitmq-password"
  }
  java_secrets = {
    db-password       = random_password.postgres.result
    rabbitmq-password = random_password.rabbitmq.result
  }

  image = { for app in ["api", "loading-processor", "portal", "payment-simulator"] :
  app => "${var.image_prefix}-${app}:${var.transitflow_version}" }
}

# --- RabbitMQ --------------------------------------------------------------------------------------

# Porta AMQP só dentro do ambiente (ingress TCP interno, que exige rede virtual própria).
# Sem volume: um contêiner novo começa com as filas vazias (ver limitações no guia).
resource "azurerm_container_app" "rabbitmq" {
  name                         = "rabbitmq"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  secret {
    name  = "rabbitmq-password"
    value = random_password.rabbitmq.result
  }

  ingress {
    external_enabled = false
    transport        = "tcp"
    target_port      = 5672
    exposed_port     = 5672
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "rabbitmq"
      image  = "rabbitmq:4-alpine"
      cpu    = 0.5
      memory = "1Gi"

      env {
        name  = "RABBITMQ_DEFAULT_USER"
        value = "transitflow"
      }
      env {
        name        = "RABBITMQ_DEFAULT_PASS"
        secret_name = "rabbitmq-password"
      }

      liveness_probe {
        transport        = "TCP"
        port             = 5672
        initial_delay    = 20
        interval_seconds = 10
      }
    }
  }
}

# --- Keycloak --------------------------------------------------------------------------------------

# O realm é o mesmo arquivo do ambiente local. Ele chega ao contêiner como segredo e é gravado no
# diretório de importação antes da subida; os marcadores ${...} do arquivo recebem a URL do portal,
# o segredo do simulador e a senha dos usuários de demonstração.
resource "azurerm_container_app" "keycloak" {
  name                         = "keycloak"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  secret {
    name  = "db-password"
    value = random_password.postgres.result
  }
  secret {
    name  = "admin-password"
    value = random_password.keycloak_admin.result
  }
  secret {
    name  = "payment-simulator-secret"
    value = random_password.payment_simulator.result
  }
  secret {
    name  = "demo-password"
    value = random_password.demo_users.result
  }
  secret {
    name  = "realm"
    value = file("${path.module}/../keycloak/transitflow-realm.json")
  }

  ingress {
    external_enabled = true
    target_port      = 8080
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name    = "keycloak"
      image   = "quay.io/keycloak/keycloak:26.8.3"
      cpu     = 1
      memory  = "2Gi"
      command = ["/bin/bash", "-c"]
      args = [<<-EOT
        mkdir -p /opt/keycloak/data/import &&
        printf '%s' "$TRANSITFLOW_REALM" > /opt/keycloak/data/import/transitflow-realm.json &&
        exec /opt/keycloak/bin/kc.sh start --import-realm
      EOT
      ]

      dynamic "env" {
        for_each = {
          KC_DB                       = "postgres"
          KC_DB_URL                   = "jdbc:postgresql://${local.db_host}:5432/keycloak?sslmode=require"
          KC_DB_USERNAME              = azurerm_postgresql_flexible_server.main.administrator_login
          KC_HOSTNAME                 = local.keycloak_url
          KC_HTTP_ENABLED             = "true" # TLS termina no ingress do Container Apps
          KC_PROXY_HEADERS            = "xforwarded"
          KC_HEALTH_ENABLED           = "true"
          KC_BOOTSTRAP_ADMIN_USERNAME = "admin"
          TRANSITFLOW_PORTAL_URL      = local.portal_url
        }
        content {
          name  = env.key
          value = env.value
        }
      }
      dynamic "env" {
        for_each = {
          KC_DB_PASSWORD              = "db-password"
          KC_BOOTSTRAP_ADMIN_PASSWORD = "admin-password"
          PAYMENT_SIMULATOR_SECRET    = "payment-simulator-secret"
          TRANSITFLOW_DEMO_PASSWORD   = "demo-password"
          TRANSITFLOW_REALM           = "realm"
        }
        content {
          name        = env.key
          secret_name = env.value
        }
      }

      # Primeira subida: build do Keycloak para PostgreSQL e criação do esquema
      startup_probe {
        transport               = "HTTP"
        port                    = 9000
        path                    = "/health/started"
        initial_delay           = 30
        interval_seconds        = 15
        failure_count_threshold = 10
      }
      readiness_probe {
        transport        = "HTTP"
        port             = 9000
        path             = "/health/ready"
        interval_seconds = 10
      }
    }
  }

  depends_on = [azurerm_postgresql_flexible_server_database.keycloak]
}

# --- API -------------------------------------------------------------------------------------------

# Só ingress interno: o navegador chega à API pelo portal (/api) e o simulador pela rede do ambiente
resource "azurerm_container_app" "api" {
  name                         = "api"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  dynamic "secret" {
    for_each = local.java_secrets
    content {
      name  = secret.key
      value = secret.value
    }
  }

  ingress {
    external_enabled           = false
    target_port                = 8080
    allow_insecure_connections = true # tráfego só dentro da rede do ambiente
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "api"
      image  = local.image["api"]
      cpu    = 0.5
      memory = "1Gi"

      dynamic "env" {
        for_each = merge(local.java_env, {
          AUTH_ISSUER      = local.realm_url
          AUTH_JWK_SET_URI = "${local.realm_url}/protocol/openid-connect/certs"
        })
        content {
          name  = env.key
          value = env.value
        }
      }
      dynamic "env" {
        for_each = local.java_secret_env
        content {
          name        = env.key
          secret_name = env.value
        }
      }

      startup_probe {
        transport               = "HTTP"
        port                    = 8080
        path                    = "/actuator/health/liveness"
        initial_delay           = 10
        interval_seconds        = 5
        failure_count_threshold = 10
      }
      liveness_probe {
        transport        = "HTTP"
        port             = 8080
        path             = "/actuator/health/liveness"
        interval_seconds = 10
      }
      readiness_probe {
        transport        = "HTTP"
        port             = 8080
        path             = "/actuator/health/readiness"
        interval_seconds = 10
      }
    }
  }

  depends_on = [azurerm_postgresql_flexible_server_database.transitflow]
}

# --- Processador de carregamentos ------------------------------------------------------------------

# Ingress interno só para o coletor buscar as métricas
resource "azurerm_container_app" "loading_processor" {
  name                         = "loading-processor"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  dynamic "secret" {
    for_each = local.java_secrets
    content {
      name  = secret.key
      value = secret.value
    }
  }

  ingress {
    external_enabled           = false
    target_port                = 8081
    allow_insecure_connections = true
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "loading-processor"
      image  = local.image["loading-processor"]
      cpu    = 0.5
      memory = "1Gi"

      dynamic "env" {
        for_each = merge(local.java_env, {
          TRANSITFLOW_CARDSYSTEM_FAILURERATE = tostring(var.card_system_failure_rate)
        })
        content {
          name  = env.key
          value = env.value
        }
      }
      dynamic "env" {
        for_each = local.java_secret_env
        content {
          name        = env.key
          secret_name = env.value
        }
      }

      # Reinicia até a API ter aplicado as migrações do banco
      liveness_probe {
        transport        = "HTTP"
        port             = 8081
        path             = "/actuator/health/liveness"
        initial_delay    = 30
        interval_seconds = 10
      }
    }
  }

  depends_on = [azurerm_container_app.api]
}

# --- Simulador de pagamentos -----------------------------------------------------------------------

resource "azurerm_container_app" "payment_simulator" {
  name                         = "payment-simulator"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  secret {
    name  = "client-secret"
    value = random_password.payment_simulator.result
  }

  ingress {
    external_enabled = true
    target_port      = 8090
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "payment-simulator"
      image  = local.image["payment-simulator"]
      cpu    = 0.25
      memory = "0.5Gi"

      env {
        name  = "API_URL"
        value = "http://api"
      }
      env {
        name  = "TOKEN_URL"
        value = "${local.realm_url}/protocol/openid-connect/token"
      }
      env {
        name  = "ALLOWED_RETURN_ORIGINS"
        value = local.portal_url
      }
      env {
        name        = "CLIENT_SECRET"
        secret_name = "client-secret"
      }

      liveness_probe {
        transport = "HTTP"
        port      = 8090
        path      = "/health"
      }
    }
  }
}

# --- Portal ----------------------------------------------------------------------------------------

resource "azurerm_container_app" "portal" {
  name                         = "portal"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  ingress {
    external_enabled = true
    target_port      = 8080
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "portal"
      image  = local.image["portal"]
      cpu    = 0.25
      memory = "0.5Gi"

      dynamic "env" {
        for_each = {
          API_UPSTREAM         = "http://api"
          AUTH_AUTHORITY       = local.realm_url
          AUTH_CLIENT_ID       = "transitflow-portal"
          PAYMENT_CHECKOUT_URL = "${local.simulator_url}/checkout"
        }
        content {
          name  = env.key
          value = env.value
        }
      }

      liveness_probe {
        transport = "HTTP"
        port      = 8080
        path      = "/healthz"
      }
    }
  }
}

# --- Coletor OpenTelemetry -------------------------------------------------------------------------

# Recebe traces e logs dos serviços, busca as métricas do Actuator e envia tudo ao Application Insights.
# Os serviços continuam falando OTLP, como no ambiente local.
resource "azurerm_container_app" "otel_collector" {
  name                         = "otel-collector"
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = data.azurerm_resource_group.main.name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = var.tags

  secret {
    name  = "appinsights-connection-string"
    value = azurerm_application_insights.main.connection_string
  }

  ingress {
    external_enabled           = false
    target_port                = 4318
    allow_insecure_connections = true
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = 1

    container {
      name   = "otel-collector"
      image  = "otel/opentelemetry-collector-contrib:0.167.0"
      cpu    = 0.25
      memory = "0.5Gi"
      args   = ["--config=env:OTEL_COLLECTOR_CONFIG"]

      env {
        name  = "OTEL_COLLECTOR_CONFIG"
        value = file("${path.module}/otel-collector.yaml")
      }
      env {
        name        = "APPLICATIONINSIGHTS_CONNECTION_STRING"
        secret_name = "appinsights-connection-string"
      }

      liveness_probe {
        transport = "HTTP"
        port      = 13133
        path      = "/"
      }
    }
  }
}
