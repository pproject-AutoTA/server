terraform {
  required_version = ">= 1.9"

  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "~> 5.15"
    }
  }

  # 상태는 Azure Storage에 둔다. 값은 backend.hcl로 준다(README).
  #   terraform init -backend-config=backend.hcl
  backend "azurerm" {}
}

provider "azurerm" {
  features {}
  subscription_id = var.subscription_id

  # azurerm 5.x는 리소스 공급자를 자동으로 등록하지 않는다. 새 구독에서는 등록이 안 돼 있어
  # apply가 MissingSubscriptionRegistration으로 실패하므로 필요한 것을 명시한다.
  resource_provider_registrations = "core"
  resource_providers_to_register = [
    "Microsoft.ContainerService",
    "Microsoft.Consumption",
    "Microsoft.Logic",
  ]
}
