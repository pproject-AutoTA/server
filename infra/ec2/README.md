# infra/ec2

운영 RabbitMQ. 학교 AWS EC2 1대에 docker compose로 띄운다(ADR 0012). EC2는 Terraform으로 만들지 않으므로 이 문서가 재현 기록이다.

| 파일 | 내용 |
| --- | --- |
| `docker-compose.yml` | RabbitMQ 4.3, 포트, 계정 3개 |
| `rabbitmq.conf` | TLS 설정. 평문 AMQP는 닫는다 |
| `definitions.json` | 큐 8개와 `autota.dlx`. `infra/local/rabbitmq/definitions.json`과 같은 내용이어야 한다 |
| `.env.example` | 계정 값의 키 이름 |

계정 값(`.env`)과 인증서(`certs/`)는 EC2에만 둔다. 저장소에 올리지 않는다.

## 포트

| 포트 | 용도 | 여는 범위 |
| --- | --- | --- |
| 5671 | AMQPS. 세 서비스가 붙는다 | 보안 그룹에서 AKS 아웃바운드 IP만 |
| 15671 | 관리 API (TLS). core-api가 큐 적재량을 읽는다 | 보안 그룹에서 AKS 아웃바운드 IP만 |
| 15672 | 관리 UI (평문) | EC2의 127.0.0.1만. SSH 터널로 본다 |
| 22 | SSH | 팀원 IP만 |

## 계정

| 계정 | 쓰는 곳 | 권한 |
| --- | --- | --- |
| 서비스 (`RABBITMQ_USERNAME`) | core-api, judge-worker, lint-worker | 발행·소비. 큐를 만들거나 지우지 못한다. 관리 API에 들어가지 못한다 |
| 관리자 (`RABBITMQ_ADMIN_USERNAME`) | 사람 (SSH 터널로 관리 UI) | 전부 |
| 모니터 (`RABBITMQ_MONITOR_USERNAME`) | core-api의 큐 적재량 조회 | 관리 API에서 큐 상태 읽기. 메시지는 읽지 못한다 |

서비스 계정에 큐 선언 권한이 없으므로, 서비스 코드가 큐를 선언하면 403으로 채널이 닫힌다. 큐는 `definitions.json`으로만 만든다(`contracts/README.md`). 큐가 있는지 확인하는 passive 선언은 된다.

## 처음 한 번

EC2에 Docker와 compose 플러그인이 깔려 있어야 한다.

인스턴스에 탄력 IP(EIP) `54.180.222.74`를 연결해 쓴다(ADR 0012). 아래의 `<공인 IP>`가 이 주소다. 인스턴스를 중지했다 시작해도 주소가 바뀌지 않는다.

### 1. 파일 올리기

```bash
scp -r infra/ec2 <계정>@<공인 IP>:~/autota-broker
ssh <계정>@<공인 IP>
cd ~/autota-broker
```

### 2. 인증서 발급

자체 서명 CA를 쓴다(ADR 0012). 서버 인증서의 SAN에 공인 IP를 넣는다. 유효기간은 2년이다.

```bash
mkdir certs && cd certs

# CA. ca-key.pem은 서버 인증서를 다시 발급할 때 쓴다. 지우지 않는다.
openssl req -x509 -newkey rsa:4096 -nodes -days 730 \
  -keyout ca-key.pem -out ca.pem -subj "/CN=AutoTA Broker CA"

# 서버 인증서
openssl req -newkey rsa:2048 -nodes \
  -keyout server-key.pem -out server.csr -subj "/CN=autota-broker"
printf 'subjectAltName=IP:<공인 IP>\nextendedKeyUsage=serverAuth\n' > san.ext
openssl x509 -req -in server.csr -CA ca.pem -CAkey ca-key.pem -CAcreateserial \
  -days 730 -extfile san.ext -out server.pem

# 컨테이너의 rabbitmq 사용자(uid 999)가 읽을 수 있게 한다.
sudo chown 999:999 server-key.pem && sudo chmod 600 server-key.pem
rm server.csr san.ext
cd ..
```

- `ca.pem`은 비밀이 아니다. 세 서비스가 서버를 검증할 때 쓰므로 K8s Secret으로 배포한다.
- `ca-key.pem`과 `server-key.pem`은 EC2 밖으로 내보내지 않는다.

### 3. 계정 값

```bash
cp .env.example .env
vi .env          # 여섯 값을 채운다. 큰따옴표(")와 역슬래시(\)는 쓰지 않는다.
chmod 600 .env
```

### 4. 띄우기

```bash
docker compose up -d
docker compose ps        # STATUS가 healthy가 될 때까지 30초쯤 걸린다
```

### 5. 보안 그룹

AWS 콘솔에서 인바운드 규칙을 추가한다. 소스는 AKS 아웃바운드 IP다.

```bash
# AKS 아웃바운드 IP (로컬에서)
az network public-ip list -g MC_autota-rg_autota-aks_koreacentral \
  --query "[?starts_with(name, 'kubernetes') == \`false\`].ipAddress" -o tsv
```

| 포트 | 소스 |
| --- | --- |
| 5671 | `<AKS 아웃바운드 IP>/32` |
| 15671 | `<AKS 아웃바운드 IP>/32` |

15672는 규칙을 만들지 않는다.

## 확인

EC2 안에서.

```bash
# 리스너: 5671(amqp/ssl), 15671(https), 15672(http)가 나오고 5672는 없어야 한다
docker compose exec rabbitmq rabbitmq-diagnostics -q listeners

# 큐 8개가 모두 quorum인지
docker compose exec rabbitmq rabbitmqctl -q list_queues name type

# 인증서: "Verify return code: 0 (ok)"
echo | openssl s_client -connect <공인 IP>:5671 -CAfile certs/ca.pem -verify_return_error 2>&1 | grep "Verify return"

# 모니터 계정으로 큐 상태 읽기
curl --cacert certs/ca.pem -u <모니터 계정> https://<공인 IP>:15671/api/queues
```

보안 그룹은 AKS 안의 파드에서 5671에 붙여 확인한다. 허용하지 않은 IP에서는 연결이 맺어지지 않아야 한다.

## 관리 UI 보기

```bash
ssh -L 15672:localhost:15672 <계정>@<공인 IP>
```

브라우저에서 `http://localhost:15672`를 열고 관리자 계정으로 들어간다.

## 바꿀 때

| 바꾸는 것 | 방법 |
| --- | --- |
| 계정 비밀번호 | `.env`를 고치고 `docker compose up -d --force-recreate`. 서비스의 K8s Secret도 같이 바꾼다 |
| 계정 이름 | 위와 같다. 다만 옛 계정은 남으므로 `rabbitmqctl delete_user <이름>`으로 지운다 |
| 큐 추가 | `definitions.json`(로컬 것도 같이)을 고치고 `--force-recreate`. 큐를 쓰는 서비스를 배포하기 전에 한다 |
| 기존 큐의 인자 | 큐를 지우고 다시 만들어야 한다. 쌓인 메시지가 사라지므로 큐가 비었을 때 한다 |
| 인증서 갱신 | 2번의 서버 인증서 부분만 다시 하고 `--force-recreate`. CA를 새로 만들면 서비스의 `ca.pem`도 바꾼다 |
| 탄력 IP를 바꿈 | ① 2번의 서버 인증서 부분을 새 IP로 다시 하고 `--force-recreate` ② `deploy/`의 브로커 주소를 새 IP로 고쳐 배포한다. CA는 그대로라 `ca.pem`은 바꾸지 않는다 |
| EC2를 중지했다 시작함 | 주소는 그대로다. 컨테이너는 `restart: unless-stopped`라 알아서 다시 뜬다 |
| AKS를 다시 만듦 | 아웃바운드 IP가 바뀐다. 보안 그룹 두 규칙의 소스를 고친다 |

`--force-recreate`는 컨테이너만 다시 만든다. 큐에 쌓인 메시지는 볼륨(`rabbitmq-data`)에 남는다. `docker compose down -v`는 볼륨까지 지우므로 쓰지 않는다.

## 지금 구성의 한계

- **EC2 1대라 단일 장애점이다.** 브로커가 내려가면 채점이 멈춘다.
- **인증서가 2년 뒤 만료된다.** 알림은 없다. 프로젝트 기간보다 길어 따로 관리하지 않는다.
- **지금 EC2에 올라가 있는 파일은 이 폴더보다 오래됐다.** 계정이 관리자 하나뿐이고 15671이 열려 있지 않다. 큐는 이 폴더보다 2개(`run.queue`, `run.result.queue`) 적다. 이 둘이 없으면 코드 실행 요청이 500으로 끝난다(제출 채점은 그대로 된다). 계정을 셋으로 나누려면 이 폴더의 파일로 바꾸고 `.env`를 다시 채운 뒤 서비스의 `broker-secret`도 바꾼다.
- **두 `definitions.json`이 같은지는 사람이 확인한다.** 자동으로 비교하지 않는다.
