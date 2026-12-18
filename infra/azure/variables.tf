variable "resource_group_name" {
  description = "Grupo de recursos criado pelo bootstrap.sh. Tudo o que o Terraform cria fica dentro dele."
  type        = string
  default     = "transitflow-demo"
}

variable "transitflow_version" {
  description = "Tag das imagens publicadas no GHCR (por exemplo 0.10.0, ou sha-<commit>)."
  type        = string
  default     = "0.10.0"
}

variable "image_prefix" {
  description = "Prefixo das imagens; cada aplicação acrescenta -api, -portal etc."
  type        = string
  default     = "ghcr.io/gfaria0101/transitflow"
}

variable "card_system_failure_rate" {
  description = "Fração de chamadas ao sistema de cartões simulado que falham (0 a 1), para demonstrar as novas tentativas."
  type        = number
  default     = 0

  validation {
    condition     = var.card_system_failure_rate >= 0 && var.card_system_failure_rate <= 1
    error_message = "Use um valor entre 0 e 1."
  }
}

variable "postgres_sku" {
  description = "SKU do PostgreSQL Flexible Server. B_Standard_B1ms é o menor e basta para a demonstração."
  type        = string
  default     = "B_Standard_B1ms"
}

variable "tags" {
  description = "Tags aplicadas a todos os recursos."
  type        = map(string)
  default = {
    project     = "transitflow"
    environment = "demo"
  }
}
