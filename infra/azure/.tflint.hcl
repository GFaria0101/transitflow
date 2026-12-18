plugin "terraform" {
  enabled = true
  preset  = "recommended"
}

plugin "azurerm" {
  enabled = true
  version = "0.33.0"
  source  = "github.com/terraform-linters/tflint-ruleset-azurerm"
}

# Ambiente de demonstração, criado e removido por inteiro: proteger o banco contra destroy impediria
# justamente a remoção. Um ambiente com dados reais teria prevent_destroy no PostgreSQL.
rule "azurerm_resources_missing_prevent_destroy" {
  enabled = false
}
