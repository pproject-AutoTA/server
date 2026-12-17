# deploy

AKS에 올리는 K8s 매니페스트. 클러스터는 `infra/terraform/`으로 먼저 만든다.

| 폴더 | 내용 | 누가 적용하나 |
| --- | --- | --- |
| `bootstrap/` | `autota` 네임스페이스, 배포 계정(ServiceAccount·Role) | 사람이 클러스터를 만든 직후 한 번 |
| `bootstrap/judge.yaml` | 채점 Job이 뜨는 `judge` 네임스페이스, NetworkPolicy, judge-worker 계정과 권한 | 사람이 한 번 |
| `core-api/` | core-api Deployment·Service | GitHub Actions (`develop` push) |
| `judge-worker/` | judge-worker Deployment | GitHub Actions (`develop` push) |
| `lint-worker/` | lint-worker Deployment | GitHub Actions (`develop` push) |
| `edge/` | 외부 진입 프록시(Caddy). HTTPS 인증서를 받아 core-api로 넘긴다 | 사람이 한 번 |

Secret은 저장소에 두지 않는다. 아래 명령으로 사람이 직접 만든다.

## 처음 한 번 (클러스터를 만들 때마다)

명령은 저장소 루트에서 실행한다. 중간에 만드는 `core-api.env`, `broker.env`, `deployer.kubeconfig`에는 비밀번호와 토큰이 들어간다. `.gitignore`에 넣어 뒀지만 만든 뒤 바로 지운다.

### 1. 네임스페이스와 배포 계정

```bash
kubectl apply -f deploy/bootstrap/namespace.yaml
kubectl apply -f deploy/bootstrap/deployer-rbac.yaml
```

### 2. core-api 설정 Secret

이미지에는 `application.yml`(로컬 기본값)만 들어 있다. 서버 값은 Spring 표준 이름의 환경 변수로 덮어쓴다. `.env.example`의 `DB_URL` 같은 이름은 적용되지 않는다.

`core-api.env`를 만들어 값을 채운다.

```
SPRING_DATASOURCE_URL=jdbc:postgresql://<Supabase 공유 풀러 호스트>:5432/postgres
SPRING_DATASOURCE_USERNAME=<풀러 계정>
SPRING_DATASOURCE_PASSWORD=<비밀번호>
JWT_SECRET=<32자 이상 랜덤 문자열>
```

```bash
kubectl -n autota create secret generic core-api-secret --from-env-file=core-api.env
rm core-api.env
```

- DB는 Supabase **공유 풀러의 세션 모드(포트 5432)**로 붙는다. 직접 연결은 IPv6 전용이고, 트랜잭션 모드(6543)는 prepared statement를 지원하지 않는다(ADR 0005).
- `JWT_SECRET`을 빠뜨리면 `application.yml`의 로컬용 더미 키로 뜬다. 반드시 넣는다.
- 이 Secret이 없으면 Pod가 뜨지 않는다.

### 2-1. 브로커 Secret

운영 RabbitMQ(`infra/ec2/`)에 붙는 계정과 CA 인증서다. 주소와 포트는 `core-api/deployment.yaml`에 적혀 있다.

`broker.env`를 만들어 EC2 `.env`의 서비스 계정 값을 채운다.

```
SPRING_RABBITMQ_USERNAME=<서비스 계정>
SPRING_RABBITMQ_PASSWORD=<비밀번호>
```

```bash
kubectl -n autota create secret generic broker-secret --from-env-file=broker.env
rm broker.env

# EC2의 certs/ca.pem을 받아 온다. 비밀은 아니다. ca-key.pem과 server-key.pem은 가져오지 않는다.
kubectl -n autota create secret generic broker-ca --from-file=ca.pem=ca.pem
```

- 두 Secret이 없으면 Pod가 뜨지 않는다.
- core-api는 `ca.pem`으로 브로커의 서버 인증서를 검증한다. 인증서의 SAN이 접속 주소(탄력 IP)와 다르면 연결이 실패한다.
- 계정 값을 바꾸면 Secret을 다시 만들고 `kubectl -n autota rollout restart deployment/core-api`를 한다.

### 3. 이미지 받기

GHCR의 `core-api` 패키지는 지금 **비공개**다. 둘 중 하나를 해야 Pod가 이미지를 받는다. 하지 않으면 `ImagePullBackOff`로 롤아웃이 실패한다.

- 패키지를 공개로 바꾼다(조직 Packages → `core-api` → Package settings). 이 경우 아래 Secret은 필요 없다.
- 비공개로 두고, `read:packages` 권한만 있는 **classic** 개인 액세스 토큰으로 Secret을 만든다.

```bash
kubectl -n autota create secret docker-registry ghcr-pull \
  --docker-server=ghcr.io --docker-username=<GitHub 계정> --docker-password=<토큰>
```

### 4. 손으로 한 번 적용해 확인

`deploy/core-api/kustomization.yaml`의 `newTag`를 GHCR에 있는 최신 커밋 SHA로 바꾼 뒤 적용한다. Actions의 마지막 `core-api` 성공 실행이 올린 SHA를 쓴다. 이 변경은 커밋하지 않는다.

```bash
kubectl apply -k deploy/core-api
kubectl -n autota rollout status deployment/core-api
```

core-api Service는 클러스터 안에서만 열린다. 밖에서는 아래 프록시를 거친다.

### 4-1. 외부 진입 프록시와 HTTPS

```bash
kubectl apply -k deploy/edge
kubectl -n autota get service caddy   # EXTERNAL-IP를 도메인의 A 레코드에 넣는다
curl https://autota-dev.p-e.kr/actuator/health
```

- 도메인은 `deploy/edge/Caddyfile`에 적혀 있다. 바꾸면 다시 적용한다.
- A 레코드가 이 IP를 가리키면 Caddy가 Let's Encrypt 인증서를 알아서 받고 갱신한다. 80·443이 밖에서 열려 있어야 한다.
- 인증서는 디스크(`caddy-data`)에 남는다. 이 PVC를 지우면 다시 발급받는데, 같은 도메인은 주 5회까지만 된다.

### 4-2. 채점 (judge-worker)

judge-worker는 `autota` 네임스페이스에 뜨고, 제출마다 `judge` 네임스페이스의 채점 노드 풀에 Job을 띄운다.

채점 노드 풀을 1대로 올린다. `infra/terraform/terraform.tfvars`의 `judge_node_count`를 1로 바꾸고 적용한다.

```bash
terraform -chdir=infra/terraform apply
```

네임스페이스와 권한을 만든다.

```bash
kubectl apply -f deploy/bootstrap/judge.yaml
```

채점 이미지(`judge-image`)가 GHCR에서 비공개면 `judge` 네임스페이스에도 `ghcr-pull`이 있어야 한다. 3번과 같은 명령을 네임스페이스만 바꿔 실행한다.

```bash
kubectl -n judge create secret docker-registry ghcr-pull \
  --docker-server=ghcr.io --docker-username=<GitHub 계정> --docker-password=<토큰>
```

그다음부터는 워크플로가 배포한다. 손으로 적용할 때는 `deploy/judge-worker`의 `JUDGE_IMAGE_TAG` 두 군데(`kustomization.yaml`, `deployment.yaml`)를 GHCR에 있는 커밋 SHA로 바꾼 뒤 `kubectl apply -k deploy/judge-worker`를 한다. 이 변경은 커밋하지 않는다.

확인한다.

```bash
kubectl -n autota rollout status deployment/judge-worker
kubectl -n autota logs deployment/judge-worker --tail=20
# 제출을 하나 넣으면 judge에 Job이 떴다가 사라진다
kubectl -n judge get jobs,pods --watch
```

- NetworkPolicy는 정책 엔진이 있어야 동작한다. 이 클러스터는 Cilium을 켜 뒀다(`infra/terraform/main.tf`).
- `deploy/bootstrap/judge.yaml`의 Role을 고치면 위 명령으로 다시 적용한다. 배포 계정에는 이 권한이 없어 워크플로가 대신 하지 않는다.
- 채점 노드가 0대면 Job이 뜨지 못하고, 제출은 `SCHEDULE_TIMEOUT`으로 4번 시도한 뒤 `FAILED`가 된다.
- 브로커 Secret(`broker-secret`, `broker-ca`)은 core-api와 같이 쓴다(2-1).

### 4-3. 허용 요소 검사 (lint-worker)

따로 만들 것은 없다. 브로커 Secret(`broker-secret`, `broker-ca`)과 `ghcr-pull`은 core-api와 같이 쓴다(2-1, 3). `broker-secret`의 키가 `SPRING_`으로 시작해서 매니페스트가 이름을 바꿔 넣는다. K8s API를 쓰지 않아 계정과 권한도 필요 없다.

워크플로가 배포한다. 손으로 적용할 때는 `deploy/lint-worker/kustomization.yaml`의 `newTag`를 GHCR에 있는 커밋 SHA로 바꾼 뒤 적용한다. 이 변경은 커밋하지 않는다.

```bash
kubectl apply -k deploy/lint-worker
kubectl -n autota rollout status deployment/lint-worker
# "lint.queue 소비를 시작한다"가 보여야 한다
kubectl -n autota logs deployment/lint-worker --tail=20
```

- 헬스 엔드포인트가 없어 프로브를 걸지 않았다. 설정이 틀려 뜨자마자 끝나는 배포는 롤아웃이 끝나지 않아 드러난다(`minReadySeconds`). 브로커에 붙지 못하는 것은 드러나지 않는다. 프로세스가 살아서 5초마다 다시 붙기 때문이다. 로그의 `브로커와 끊겼다` 경고나 운영 현황(`GET /api/v1/admin/status`)의 lint 워커 수로 본다.
- GHCR의 `lint-worker` 패키지는 워크플로가 처음 푸시할 때 생긴다. 비공개로 생기면 `ghcr-pull`의 토큰이 이 패키지를 읽을 수 있어야 한다. 못 읽으면 Pod가 `ImagePullBackOff`에 머문다.
- core-api가 `LintRequest`를 보내기 전에는 붙어서 기다리기만 한다.

### 5. 계정 넣기

테이블은 Hibernate가 만들지만 비어 있다. 회원가입 API가 없어(ADR 0007) 계정이 없으면 모든 API가 401이다. `sql/seed.sql`이 생기기 전까지는 bcrypt로 해시한 가짜 계정을 Supabase SQL 편집기로 직접 넣는다. 실제 학생·교수 정보는 넣지 않는다.

### 6. GitHub Actions 연결

배포 계정의 토큰으로 kubeconfig를 만들어 저장소 Secret에 넣는다.

```bash
SERVER=$(kubectl config view --minify -o jsonpath='{.clusters[0].cluster.server}')
CA=$(kubectl -n autota get secret deployer-token -o jsonpath='{.data.ca\.crt}')
TOKEN=$(kubectl -n autota get secret deployer-token -o jsonpath='{.data.token}' | base64 -d)

cat > deployer.kubeconfig <<EOF
apiVersion: v1
kind: Config
clusters:
  - name: autota
    cluster:
      server: ${SERVER}
      certificate-authority-data: ${CA}
users:
  - name: deployer
    user:
      token: ${TOKEN}
contexts:
  - name: autota
    context:
      cluster: autota
      user: deployer
      namespace: autota
current-context: autota
EOF

gh secret set KUBE_CONFIG < deployer.kubeconfig
rm deployer.kubeconfig
gh variable set AKS_DEPLOY --body true
```

이후 `develop`에 머지되면 워크플로가 새 이미지를 올리고 클러스터에 적용한다.

## 배포 잡 켜고 끄기

배포 잡은 저장소 변수 `AKS_DEPLOY`가 `true`일 때만 돈다. 아니면 건너뛴다(실패하지 않는다).

```bash
gh variable set AKS_DEPLOY --body false   # 클러스터를 내려 둘 때
gh variable set AKS_DEPLOY --body true    # 다시 올린 뒤
```

꺼 둔 동안 머지된 변경은 이미지만 올라가고 클러스터에는 나가지 않는다. 다시 켠 뒤 현재 `develop`을 내보내려면 워크플로를 수동으로 실행한다.

```bash
gh workflow run core-api.yml --ref develop
gh workflow run judge-worker.yml --ref develop
gh workflow run lint-worker.yml --ref develop
```

## 배포 계정 토큰 바꾸기

토큰은 만료되지 않는다. 새어 나갔거나 팀원이 바뀌면 다시 만든다.

```bash
kubectl -n autota delete secret deployer-token
kubectl apply -f deploy/bootstrap/deployer-rbac.yaml
```

그다음 위 6단계로 `KUBE_CONFIG`를 다시 넣는다.

## 지금 구성의 한계

- **공인 IP는 고정이 아니다.** `caddy` Service나 클러스터를 다시 만들면 바뀌고, 그때는 도메인의 A 레코드를 새 IP로 고쳐야 한다. 지금 클러스터의 Service에는 기존 IP(`loadBalancerIP`)를 손으로 고정해 뒀다. 저장소 매니페스트에는 없다.
- **외부 진입은 Ingress가 아니라 Caddy 하나다.** `docs/architecture.md`는 Ingress를 전제로 하지만 컨트롤러를 정하지 못해, 서비스가 core-api 하나인 동안은 프록시로 대신한다. 서비스가 늘면 `Caddyfile`에 경로를 추가하거나 Ingress로 바꾼다.
- **IP로 직접 들어오면 인증서 오류가 난다.** 도메인으로만 접속한다.
- **CORS는 로컬 오리진과 Vercel 프론트(`https://autota-one.vercel.app`)만 허용한다.** 프론트 주소가 늘면 `deployment.yaml`의 `CORS_ALLOWED_ORIGINS`에 추가한다. Vercel 미리보기 배포 주소는 허용하지 않는다.
- **테이블은 Hibernate가 만든다.** `SPRING_JPA_HIBERNATE_DDL_AUTO=update`를 준다. 컬럼 삭제·타입 변경과 enum 값 추가(`role` 체크 제약)는 반영되지 않는다. `sql/schema.sql`이 들어오면 지운다.
- **브로커가 내려가면 `/actuator/health`가 DOWN이 된다.** Pod의 liveness·readiness는 RabbitMQ를 보지 않아 재시작되지는 않는다. 제출 API와 운영 현황 API만 실패한다.
- **손으로 `kubectl apply -k`를 하면 저장소에 적힌 `newTag`로 되돌아간다.** 평소 배포는 워크플로에 맡긴다.
- **Supabase 무료 프로젝트가 일시 정지되면** Pod가 기동에 실패한다(ADR 0005).
- **클러스터를 다시 만들면** 위의 "처음 한 번"을 전부 다시 한다. API 서버 주소와 토큰이 바뀌어 `KUBE_CONFIG`도 다시 넣어야 한다.
