terraform {
  required_version = ">= 1.10"

  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "~> 5.16"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.9"
    }
  }

  # Estado remoto num storage account criado pelo bootstrap.sh; valores em backend.hcl
  backend "azurerm" {}
}

provider "azurerm" {
  features {}

  # Os provedores de recursos são registrados uma vez pelo bootstrap.sh. Assim a identidade que
  # aplica o Terraform só precisa de permissão no grupo de recursos, não na assinatura.
  resource_provider_registrations = "none"
}
