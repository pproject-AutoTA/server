# 쓰지 않는 시간에 클러스터를 내렸다가 다시 올린다(ADR 0010).
# Logic App이 정해진 시각에 자기 관리 ID로 AKS의 stop/start API를 부른다.
# Azure Automation은 학생 구독에서 만들 수 있는 리전이 구독의 허용 리전과 겹치지 않아 쓰지 못한다.
# auto_stop_enabled = false 로 두면 아무것도 만들지 않는다.

locals {
  power_actions = var.auto_stop_enabled ? {
    stop  = var.auto_stop_hour
    start = var.auto_start_hour
  } : {}
}

# Logic App이 할 수 있는 일을 클러스터 조회·시작·정지로만 묶는다.
resource "azurerm_role_definition" "aks_power" {
  count       = var.auto_stop_enabled ? 1 : 0
  name        = "${var.name_prefix}-aks-power"
  scope       = azurerm_kubernetes_cluster.main.id
  description = "AKS 클러스터 조회, 시작, 정지"

  permissions {
    actions = [
      "Microsoft.ContainerService/managedClusters/read",
      "Microsoft.ContainerService/managedClusters/start/action",
      "Microsoft.ContainerService/managedClusters/stop/action",
    ]
  }

  assignable_scopes = [azurerm_kubernetes_cluster.main.id]
}

resource "azurerm_logic_app_workflow" "aks_power" {
  for_each            = local.power_actions
  name                = "${var.name_prefix}-aks-${each.key}"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name

  identity {
    type = "SystemAssigned"
  }
}

resource "azurerm_role_assignment" "aks_power" {
  for_each           = local.power_actions
  scope              = azurerm_kubernetes_cluster.main.id
  role_definition_id = azurerm_role_definition.aks_power[0].role_definition_resource_id
  principal_id       = azurerm_logic_app_workflow.aks_power[each.key].identity[0].principal_id
  principal_type     = "ServicePrincipal"
}

resource "azurerm_logic_app_trigger_recurrence" "aks_power" {
  for_each     = local.power_actions
  name         = "daily"
  logic_app_id = azurerm_logic_app_workflow.aks_power[each.key].id
  frequency    = "Day"
  interval     = 1
  time_zone    = "Korea Standard Time"
  # 시작 시각이 없으면 저장하는 순간 한 번 실행된다. 과거 시각을 주면 스케줄만 따른다.
  start_time = "2026-01-01T00:00:00Z"

  schedule {
    at_these_hours   = [each.value]
    at_these_minutes = [0]
  }

  # 액션과 권한이 준비된 뒤에 트리거를 건다. 먼저 만들면 할 일 없는 워크플로가 돈다.
  depends_on = [azurerm_logic_app_action_custom.aks_power]
}

# 이미 원하는 상태면 API가 오류를 돌려주고 그 실행만 실패로 남는다. 클러스터에는 영향이 없다.
resource "azurerm_logic_app_action_custom" "aks_power" {
  for_each     = local.power_actions
  name         = "aks-${each.key}"
  logic_app_id = azurerm_logic_app_workflow.aks_power[each.key].id

  body = jsonencode({
    type = "Http"
    inputs = {
      method = "POST"
      uri    = "https://management.azure.com${azurerm_kubernetes_cluster.main.id}/${each.key}?api-version=2024-09-01"
      authentication = {
        type     = "ManagedServiceIdentity"
        audience = "https://management.azure.com/"
      }
    }
    runAfter = {}
  })

  depends_on = [azurerm_role_assignment.aks_power]
}
