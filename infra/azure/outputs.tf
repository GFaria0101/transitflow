output "portal_url" {
  description = "Endereço do portal."
  value       = local.portal_url
}

output "keycloak_url" {
  description = "Endereço do Keycloak (emissor dos tokens)."
  value       = local.keycloak_url
}

output "payment_simulator_url" {
  description = "Página de pagamento do provedor simulado."
  value       = local.simulator_url
}

output "application_insights_name" {
  description = "Application Insights com traces, logs e métricas."
  value       = azurerm_application_insights.main.name
}

output "demo_password" {
  description = "Senha dos usuários de demonstração (ana, bruno, carla, diego) neste ambiente."
  value       = random_password.demo_users.result
  sensitive   = true
}

output "payment_simulator_secret" {
  description = "Segredo do cliente payment-simulator, usado pelo scripts/demo.py."
  value       = random_password.payment_simulator.result
  sensitive   = true
}

output "keycloak_admin_password" {
  description = "Senha do usuário admin do Keycloak."
  value       = random_password.keycloak_admin.result
  sensitive   = true
}
