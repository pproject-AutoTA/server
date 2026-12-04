# infra/terraform

AKS 클러스터를 만든다. 구성은 `docs/architecture.md` §5, 근거는 ADR 0008·0010.

| 만드는 것 | 값 |
| --- | --- |
| 리소스 그룹 | `autota-rg` (koreacentral) |
| VNet·서브넷 | `10.10.0.0/16`, 노드 서브넷 `10.10.0.0/24` |
| AKS | Free tier, Azure CNI Overlay + Cilium(NetworkPolicy), 노드 OS 자동 업그레이드 끔 |
| 서비스 노드 풀 `system` | `Standard_B2ls_v2` 1대, `maxPods` 40 |
| 채점 노드 풀 `judge` | `Standard_B2ls_v2`, taint `autota/judge=true:NoSchedule`, **기본 0대** |
| 예산 알림 | `budget_alert_emails`를 줬을 때만 |
| 자동 정지·시작 | Logic App 2개. 매일 03:00에 내리고 10:00에 올린다(한국 시간) |

채점 노드는 judge-worker를 올릴 때 `judge_node_count = 1`로 바꾼다. 그 전에는 0대로 두어 크레딧을 아낀다.

## 준비

- [Azure CLI](https://learn.microsoft.com/cli/azure/install-azure-cli), [Terraform](https://developer.hashicorp.com/terraform/install) 1.9 이상, kubectl
- `az login` 후 `az account show`로 구독을 확인한다. 상태 저장소는 Azure CLI의 기본 구독에서 찾으므로, `terraform.tfvars`의 `subscription_id`와 다르면 `az account set --subscription <ID>`로 맞춘다.
- 쿼터와 SKU는 구독마다 다르다. 새 구독에서는 먼저 확인한다(ADR 0008의 숫자는 구독 하나 기준이다).

```bash
az vm list-usage --location koreacentral -o table
az vm list-skus --location koreacentral --size Standard_B2ls_v2 -o table
```

## 1. 상태 저장소 만들기 (구독마다 한 번)

Terraform 상태를 둘 스토리지 계정이다. 클러스터와 다른 리소스 그룹에 두어 `terraform destroy`로 같이 지워지지 않게 한다. 계정 이름은 Azure 전체에서 유일해야 하므로 끝의 숫자를 바꾼다.

```bash
az group create --name autota-tfstate-rg --location koreacentral
az storage account create --name autotatfstate00000 --resource-group autota-tfstate-rg \
  --sku Standard_LRS --min-tls-version TLS1_2 --allow-blob-public-access false
az storage container create --name tfstate --account-name autotatfstate00000 --auth-mode login
```

## 2. 설정 파일

```bash
cp backend.hcl.example backend.hcl            # 스토리지 계정 이름을 맞춘다
cp terraform.tfvars.example terraform.tfvars  # subscription_id를 넣는다
```

두 파일은 커밋하지 않는다(`.gitignore`).

## 3. 만들기

```bash
terraform init -backend-config=backend.hcl
terraform plan
terraform apply
```

10~15분 걸린다. 끝나면 출력된 `get_credentials_command`로 kubectl을 붙인다.

```bash
az aks get-credentials --resource-group autota-rg --name autota-aks
kubectl get nodes
```

첫 `apply`는 리소스 공급자 등록(`Microsoft.ContainerService` 등)부터 하므로 몇 분 더 걸릴 수 있다.

`.terraform.lock.hcl`은 프로바이더 버전을 고정하는 파일이다. 커밋돼 있으며, 프로바이더를 올릴 때만 `terraform init -upgrade`로 바꾼다.

상태 파일에는 클러스터 관리자 접속 정보가 들어간다. 상태 저장소의 스토리지 계정에 접근할 수 있는 사람은 클러스터 관리자와 같다.

이어서 `deploy/README.md`대로 서비스를 올린다.

## 운영

| 할 일 | 명령 |
| --- | --- |
| 쓰지 않을 때 내리기 | `az aks stop --resource-group autota-rg --name autota-aks` |
| 다시 올리기 | `az aks start --resource-group autota-rg --name autota-aks` |
| 채점 노드 켜기 | `terraform.tfvars`에서 `judge_node_count = 1` 후 `terraform apply` |
| 전부 지우기 | `terraform destroy` |

- 내리고 올리는 사이에는 15~30분 간격을 둔다(`docs/architecture.md` §6).
- **내려 둔 클러스터에는 `terraform apply`를 할 수 없다.** 먼저 `az aks start`로 올린 뒤 적용한다. `terraform destroy`는 내려 둔 상태에서도 된다.
- **내려도 비용이 0은 아니다.** 노드 요금만 멈추고 Load Balancer, 공인 IP, 디스크는 계속 과금된다.
- 내려 둔 동안에는 저장소 변수 `AKS_DEPLOY`를 `false`로 바꿔 배포 잡을 건너뛰게 한다(`deploy/README.md`).

### 자동 정지·시작

크레딧을 아끼려고 매일 03:00에 클러스터를 내리고 10:00에 다시 올린다(한국 시간). Logic App `autota-aks-stop`, `autota-aks-start`가 자기 관리 ID로 AKS의 stop/start API를 부른다. 권한은 이 클러스터의 조회·시작·정지뿐이다.

| 할 일 | 방법 |
| --- | --- |
| 시각 바꾸기 | `terraform.tfvars`에 `auto_stop_hour`, `auto_start_hour`(0~23) 후 `terraform apply` |
| 하루만 건너뛰기 (밤샘 작업, 시연 전날) | 포털에서 Logic App `autota-aks-stop`을 Disable. 끝나면 다시 Enable |
| 아예 끄기 | `auto_stop_enabled = false` 후 `terraform apply` |
| 정지 시간에 급히 쓰기 | `az aks start`. 다음 03:00에 다시 내려간다 |

- 03:00~10:00에는 서버가 응답하지 않는다. 이 시간에 `develop`에 머지하면 배포 잡이 실패하므로, 10:00 이후 워크플로를 수동으로 다시 실행한다(`deploy/README.md`).
- 이 시간에는 `terraform apply`도 할 수 없다.
- 이미 내려가 있거나 올라와 있는 상태에서 스케줄이 돌면 그 실행만 실패로 남는다. 클러스터에는 영향이 없다.
- Azure Automation은 쓰지 못한다. 학생 구독에서 Automation 계정을 만들 수 있는 리전이 구독의 허용 리전과 겹치지 않는다.

## 다른 구독으로 옮길 때

크레딧이 떨어지면 다른 팀원 구독에 다시 만든다(ADR 0010).

1. `az login` 후 `az account set`으로 새 구독을 고르고, "준비"의 쿼터·SKU 확인을 다시 한다.
2. 새 구독에서 1번(상태 저장소)부터 다시 한다. 스토리지 계정 이름은 새로 정하고, `subscription_id`와 `backend.hcl`을 새 값으로 바꾼다.
3. `terraform init -reconfigure -backend-config=backend.hcl` 후 `terraform apply`.
4. `deploy/README.md`의 처음 한 번 하는 일(네임스페이스, Secret, 배포 계정)을 다시 한다.
5. 클러스터 아웃바운드 IP가 바뀌므로 EC2 보안 그룹의 허용 IP를 갱신한다(ADR 0012).

## 확인하지 못한 것

- 자동 정지는 실제로 돌아가는 것을 아직 보지 못했다. 시작 쪽만 시험 실행해 권한이 통하는 것을 확인했다. 정지했다 올린 뒤 Service의 공인 IP가 그대로인지도 확인하지 못했다.
- **예산 알림은 믿지 않는다.** Microsoft 문서는 Azure for Students를 Cost Management 미지원 오퍼로 적고 있어, 예산이 만들어지지 않거나 만들어져도 알림이 오지 않을 수 있다. 실패하면 `budget_alert_emails`를 비운다. 예산은 매달 0으로 돌아가고 금액 단위가 구독의 청구 통화라는 점도 맞춰야 한다. 남은 크레딧은 포털(Education 허브)에서 직접 확인한다.
- 학생 구독에는 배포 가능한 리전을 제한하는 정책이 걸려 있을 수 있다. koreacentral이 막혀 있으면 `location`을 허용된 리전으로 바꾼다.
- 새로 만든 ID에 준 네트워크 권한이 퍼지기 전에 클러스터 생성이 시작되면 권한 오류로 실패할 수 있다. 그때는 `terraform apply`를 다시 실행한다.
- AKS 문서상 B시리즈 시스템 풀은 지원 대상이 아니다. 생성이 막히면 ADR 0008의 대안으로 바꾼다.
