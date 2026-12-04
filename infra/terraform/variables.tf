variable "subscription_id" {
  description = "클러스터를 만들 Azure 구독 ID. 크레딧이 떨어지면 다른 팀원 구독으로 바꾼다(ADR 0010)."
  type        = string
}

variable "location" {
  description = "리전. 학생 구독 쿼터를 koreacentral에서 확인했다(ADR 0008)."
  type        = string
  default     = "koreacentral"
}

variable "name_prefix" {
  description = "리소스 이름 접두사."
  type        = string
  default     = "autota"
}

variable "node_vm_size" {
  description = "노드 SKU. 2 vCPU, 4 GiB(ADR 0008)."
  type        = string
  default     = "Standard_B2ls_v2"
}

variable "judge_node_count" {
  description = "채점 노드 수. judge-worker를 올리기 전에는 0으로 두어 크레딧을 아낀다. 올릴 때 1로 바꾼다."
  type        = number
  default     = 0
}

variable "budget_amount" {
  description = "월 예산. 단위는 구독의 청구 통화다(USD가 아닐 수 있다). 이 금액의 50%, 80%에서 알림을 보낸다. 매달 0으로 돌아가므로 크레딧 총액이 아니라 한 달에 쓸 금액을 넣는다."
  type        = number
  default     = 50
}

variable "budget_alert_emails" {
  description = "예산 알림을 받을 메일 주소. 비워 두면 예산을 만들지 않는다."
  type        = list(string)
  default     = []
}

variable "auto_stop_enabled" {
  description = "쓰지 않는 시간에 클러스터를 자동으로 내렸다 올릴지 여부"
  type        = bool
  default     = true
}

variable "auto_stop_hour" {
  description = "매일 클러스터를 내리는 시각 (한국 시간, 0~23시 정각)"
  type        = number
  default     = 3

  validation {
    condition     = contains(range(24), var.auto_stop_hour)
    error_message = "auto_stop_hour는 0~23 사이의 정수여야 합니다."
  }
}

variable "auto_start_hour" {
  description = "매일 클러스터를 다시 올리는 시각 (한국 시간, 0~23시 정각)"
  type        = number
  default     = 10

  validation {
    condition     = contains(range(24), var.auto_start_hour)
    error_message = "auto_start_hour는 0~23 사이의 정수여야 합니다."
  }

  validation {
    condition     = var.auto_start_hour != var.auto_stop_hour
    error_message = "auto_start_hour와 auto_stop_hour는 달라야 합니다."
  }
}
