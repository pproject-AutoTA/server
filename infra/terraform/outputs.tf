output "resource_group_name" {
  value = azurerm_resource_group.main.name
}

output "cluster_name" {
  value = azurerm_kubernetes_cluster.main.name
}

output "get_credentials_command" {
  description = "로컬 kubectl을 이 클러스터에 붙이는 명령."
  value       = "az aks get-credentials --resource-group ${azurerm_resource_group.main.name} --name ${azurerm_kubernetes_cluster.main.name}"
}

output "node_resource_group" {
  description = "AKS가 노드·LB·공인 IP를 만드는 리소스 그룹. 아웃바운드 IP를 여기서 찾는다."
  value       = azurerm_kubernetes_cluster.main.node_resource_group
}
