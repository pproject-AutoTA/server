# AutoTA 운영 클러스터. 구성은 docs/architecture.md §5, 근거는 ADR 0008·0010.

resource "azurerm_resource_group" "main" {
  name     = "${var.name_prefix}-rg"
  location = var.location
}

# --- 네트워크 ---------------------------------------------------------------

resource "azurerm_virtual_network" "main" {
  name                = "${var.name_prefix}-vnet"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
  address_space       = ["10.10.0.0/16"]
}

# 노드만 이 서브넷의 IP를 쓴다. Pod는 오버레이 대역(pod_cidr)을 쓴다.
resource "azurerm_subnet" "nodes" {
  name                 = "nodes"
  resource_group_name  = azurerm_resource_group.main.name
  virtual_network_name = azurerm_virtual_network.main.name
  address_prefixes     = ["10.10.0.0/24"]
}

# --- 클러스터 ---------------------------------------------------------------

# 직접 만든 VNet을 쓰려면 클러스터 ID에 네트워크 권한이 있어야 한다.
# 클러스터를 만들기 전에 권한을 주려고 사용자 할당 ID를 쓴다.
resource "azurerm_user_assigned_identity" "aks" {
  name                = "${var.name_prefix}-aks-identity"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
}

resource "azurerm_role_assignment" "aks_network" {
  scope                = azurerm_virtual_network.main.id
  role_definition_name = "Network Contributor"
  principal_id         = azurerm_user_assigned_identity.aks.principal_id
  # 방금 만든 ID라 디렉터리 조회가 늦을 수 있다. 유형을 명시해 조회를 건너뛴다.
  principal_type = "ServicePrincipal"
}

resource "azurerm_kubernetes_cluster" "main" {
  name                = "${var.name_prefix}-aks"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
  dns_prefix          = var.name_prefix

  # 관리 플레인 무료. 크레딧은 노드에 쓴다(ADR 0010).
  sku_tier = "Free"

  # 시연 중 노드가 재이미징·재부팅되지 않게 자동 업그레이드를 끈다(ADR 0008).
  node_os_upgrade_channel = "None"

  # 서비스 노드 풀. core-api, judge-worker, lint-worker, web이 올라간다.
  # AKS 문서는 시스템 풀에 B시리즈를 지원하지 않는다고 적지만 2026-11-09 생성 테스트에서 만들어졌다(ADR 0008).
  default_node_pool {
    name            = "system"
    vm_size         = var.node_vm_size
    node_count      = 1
    os_disk_size_gb = 30
    vnet_subnet_id  = azurerm_subnet.nodes.id

    # 48 이하라야 kubelet 메모리 예약이 줄어든다. 시스템 풀 하한은 30(ADR 0008).
    # 바꾸면 풀을 다시 만든다(아래 임시 풀을 거친다).
    max_pods = 40

    # SKU·max_pods 등 풀을 다시 만들어야 하는 변경에 쓰는 임시 풀 이름.
    temporary_name_for_rotation = "systemtmp"

    # AKS가 넣는 기본값을 명시한다. 빼면 plan마다 차이가 나온다.
    upgrade_settings {
      max_surge = "10%"
    }
  }

  # 노드는 아래 풀 정의대로만 만든다. 자동 프로비저닝(Auto)은 쿼터 6 vCPU에서 쓰지 않는다.
  node_provisioning_profile {
    mode = "Manual"
  }

  identity {
    type         = "UserAssigned"
    identity_ids = [azurerm_user_assigned_identity.aks.id]
  }

  network_profile {
    network_plugin      = "azure"
    network_plugin_mode = "overlay"

    # 정책 엔진을 명시하지 않으면 NetworkPolicy가 에러 없이 무시된다(architecture §4).
    network_data_plane = "cilium"
    network_policy     = "cilium"

    load_balancer_sku = "standard"
    pod_cidr          = "10.244.0.0/16"
    service_cidr      = "10.0.0.0/16"
    dns_service_ip    = "10.0.0.10"
  }

  depends_on = [azurerm_role_assignment.aks_network]
}

# 채점 노드 풀. taint로 채점 Job만 올라오게 한다.
resource "azurerm_kubernetes_cluster_node_pool" "judge" {
  name                  = "judge"
  kubernetes_cluster_id = azurerm_kubernetes_cluster.main.id
  mode                  = "User"
  vm_size               = var.node_vm_size
  node_count            = var.judge_node_count
  os_disk_size_gb       = 30
  vnet_subnet_id        = azurerm_subnet.nodes.id
  max_pods              = 30

  temporary_name_for_rotation = "judgetmp"

  upgrade_settings {
    max_surge = "10%"
  }

  node_taints = ["autota/judge=true:NoSchedule"]
  node_labels = {
    "autota/pool" = "judge"
  }
}

# --- 예산 알림 --------------------------------------------------------------

# 크레딧이 떨어지면 과금이 아니라 구독이 꺼진다(ADR 0010). 미리 알림을 받는다.
data "azurerm_subscription" "current" {}

resource "azurerm_consumption_budget_subscription" "main" {
  count = length(var.budget_alert_emails) > 0 ? 1 : 0

  name            = "${var.name_prefix}-budget"
  subscription_id = data.azurerm_subscription.current.id
  amount          = var.budget_amount
  time_grain      = "Monthly"

  time_period {
    # 시작일은 만드는 달의 1일이어야 한다. 만든 뒤에는 바꿀 수 없어 이후 변경은 무시한다.
    start_date = formatdate("YYYY-MM-01'T'00:00:00Z", plantimestamp())
  }

  lifecycle {
    ignore_changes = [time_period]
  }

  notification {
    operator       = "GreaterThan"
    threshold      = 50
    contact_emails = var.budget_alert_emails
  }

  notification {
    operator       = "GreaterThan"
    threshold      = 80
    contact_emails = var.budget_alert_emails
  }
}
