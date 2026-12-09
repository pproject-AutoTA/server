# judge-worker

`judge.queue`에서 채점 요청을 꺼내 채점 컨테이너를 띄우고, 결과를 `result.queue`로 보낸다. 메시지 규칙은 `contracts/README.md`, 컨테이너 쪽 규칙은 `judge-image/README.md`를 따른다.

## 실행

저장소 루트에서 `.env`를 만든 뒤 compose로 띄운다. RabbitMQ, 채점 이미지 빌드, judge-worker가 같이 뜬다.

```bash
docker compose up -d --build rabbitmq judge-image judge-worker
```

IDE에서 직접 띄울 때는 RabbitMQ만 compose로 띄우고, 채점 이미지를 미리 빌드한다. 호스트에 docker CLI가 있어야 한다.

```bash
docker build -t autota/judge-image:local judge-image
```

## 설정

`application.yml`의 값이 로컬 기본값이다. 환경 변수로 덮어쓴다.

| 환경 변수 | 기본값 | 뜻 |
| --- | --- | --- |
| `SPRING_RABBITMQ_HOST` `_PORT` `_USERNAME` `_PASSWORD` | localhost, 5672, guest | 브로커 접속 |
| `JUDGE_IMAGE` | `autota/judge-image:local` | 채점 이미지 |
| `JUDGE_WORKER_ID` | `HOSTNAME` 값, 없으면 `judge-worker` | 결과 메시지의 `workerId` |
| `JUDGE_RUN_MARGIN` | `30s` | 컨테이너 기동과 요청 전달에 주는 여유 |
| `JUDGE_CONFIRM_TIMEOUT` | `5s` | 결과 발행 뒤 브로커 확인을 기다리는 시간 |
| `JUDGE_RUNNER` | `docker` | 실행기. `docker`(로컬) 또는 `kubernetes`(운영) |

`JUDGE_RUNNER=kubernetes`일 때만 쓰는 값이다.

| 환경 변수 | 기본값 | 뜻 |
| --- | --- | --- |
| `JUDGE_KUBERNETES_NAMESPACE` | `judge` | 채점 Job을 띄우는 네임스페이스 |
| `JUDGE_KUBERNETES_START_TIMEOUT` | `60s` | Job을 만들고 컨테이너가 뜰 때까지 기다리는 시간 |
| `JUDGE_KUBERNETES_CPU` | `1` | 채점 컨테이너의 CPU(request = limit) |
| `JUDGE_KUBERNETES_IMAGE_PULL_POLICY` | `IfNotPresent` | 채점 이미지를 받는 정책 |
| `JUDGE_KUBERNETES_IMAGE_PULL_SECRET` | 없음 | 채점 이미지가 비공개일 때 쓰는 Secret 이름 |
| `JUDGE_KUBERNETES_NODE_POOL` | 없음 | 채점 노드 풀(노드 레이블 `autota/pool` 값). 비우면 아무 노드에나 뜬다 |

헬스 체크는 8081 포트의 `/actuator/health`다. 브로커에 붙지 못하면 DOWN이 된다. K8s는 `/actuator/health/liveness`와 `/readiness`를 본다.

## 처리 순서

1. 본문을 읽는다. JSON이 아니거나 계약을 어기면 `reject(requeue=false)`로 `judge.dlq`에 보낸다.
2. `JudgeStarted`를 보낸다. `attempt`는 `x-delivery-count` + 1이다.
3. 채점 컨테이너를 띄우고 받은 본문을 표준 입력으로 그대로 넘긴다.
4. 표준 출력의 케이스별 결과로 제출 판정을 내고 `JudgeResult DONE`을 보낸다.
5. 브로커가 발행을 확인하면 원래 메시지를 ack한다.

채점 자체가 실패하면 `reject(requeue=true)`로 돌려보낸다. 계약대로 대기 없이 바로 다시 받는다. 4번째 시도에서도 실패하면 `JudgeResult FAILED`를 보내고 ack한다. 컨테이너가 요청 형식 오류(종료 코드 2)를 내면 다시 해도 같으므로 첫 시도에 `FAILED`를 보낸다.

출력 비교와 케이스별 판정은 채점 컨테이너가 한다. 워커는 결과를 모으고, 컨테이너가 도중에 죽었을 때 남은 케이스를 채운다.

## 구조

| 패키지 | 내용 |
| --- | --- |
| `consumer` | `judge.queue` 소비, ack·reject, 재시도 횟수 |
| `runner` | 채점 컨테이너 실행. `JudgeRunner` 인터페이스, `DockerRunner`(로컬), `KubernetesRunner`(운영) |
| `judge` | 컨테이너 출력을 제출 판정으로 조립 |
| `publisher` | `result.queue` 발행, 발행 확인 |
| `message` | 큐 메시지 레코드 |

## 테스트

```bash
sh ./gradlew test
```

`DockerRunnerTest`는 실제 채점 이미지를 띄운다. Docker나 `autota/judge-image:local` 이미지가 없으면 건너뛴다. `ContractTest`는 `../contracts`의 스키마와 예시를 읽는다.

`KubernetesRunnerTest`의 클러스터 테스트는 `JUDGE_K8S_TEST=true`일 때만 돈다. kubectl이 테스트용 클러스터를 가리켜야 하고, 그 클러스터가 NetworkPolicy를 지원해야 한다. kind로 준비하면 이렇다(저장소 루트에서).

```bash
kind create cluster
kind load docker-image autota/judge-image:local
kubectl apply -f deploy/bootstrap/namespace.yaml -f deploy/bootstrap/judge.yaml
cd judge-worker && JUDGE_K8S_TEST=true sh ./gradlew test
```

## 운영 실행기 (KubernetesRunner)

제출 1건마다 `judge` 네임스페이스에 Job 하나를 띄운다. DockerRunner처럼 CLI(kubectl)를 부른다.

1. `kubectl create`로 Job을 만든다. 컨테이너는 표준 입력을 열어 둔 채(`stdin`, `stdinOnce`) 뜬다.
2. Pod가 뜰 때까지 기다린다. 이미지를 받지 못하면 `IMAGE_NOT_FOUND`, 시간 안에 뜨지 않으면 `SCHEDULE_TIMEOUT`이다.
3. `kubectl attach -i`로 요청을 표준 입력에 넣고 닫는다. 표준 출력으로 케이스 결과가 온다.
4. Pod의 종료 상태(종료 코드, `OOMKilled`)를 읽고 Job을 지운다.

요청을 파일로 마운트하지 않는다. 학생 코드가 같은 사용자로 돌아서 기대 출력을 읽을 수 있기 때문이다.

워커가 죽어 Job을 지우지 못하면 다음 워커가 뜰 때 `app=judge` 레이블의 Job을 모두 지운다. 채점 노드에는 Pod가 하나만 들어가서, 남은 Job이 있으면 새 Job이 뜨지 못하고 `SCHEDULE_TIMEOUT`으로 시도 횟수를 쓰기 때문이다. 워커가 1개라는 전제다. 워커를 늘리면 다른 워커가 채점 중인 Job까지 지우므로 이 정리를 먼저 고친다. 정리가 실패해도 `activeDeadlineSeconds`가 컨테이너를 끊고 `ttlSecondsAfterFinished`(5분)가 Job을 지운다.

DockerRunner와 다른 점은 이렇다.

| 항목 | DockerRunner | KubernetesRunner |
| --- | --- | --- |
| 네트워크 | `--network none` | `judge` 네임스페이스의 NetworkPolicy(기본 거부) |
| 프로세스 수 | `--pids-limit 64` | Pod에는 걸 수 없다. 아래 "아직 없는 것" |
| 작업 디렉터리 | tmpfs, `noexec`, 소유자만 접근 | 메모리 `emptyDir`(64Mi). `noexec`를 걸 수 없다 |
| `/dev/shm` | 없음(`--ipc none`) | 있다. 실행 스크립트가 케이스마다 비운다 |
| CPU | 제한 없음 | request = limit (`JUDGE_KUBERNETES_CPU`) |

## 아직 없는 것

- 운영의 프로세스 수 제한. 채점 노드 풀의 kubelet 설정(`podMaxPids`)으로 걸어야 하는데 아직 걸지 않았다. 지금은 프로세스를 마구 늘리면 메모리 상한에 먼저 걸린다.
- 채점 이미지 미리 받기. 채점 이미지 태그가 배포마다 바뀌어, 배포 뒤 첫 채점은 노드가 이미지를 새로 받는다. 그 시간이 `JUDGE_KUBERNETES_START_TIMEOUT`을 넘으면 `SCHEDULE_TIMEOUT`으로 다시 시도한다.
- 운영 클러스터에서의 공격 코드 확인. 클러스터 테스트는 kind에서 네트워크 접속, 루트 쓰기, 메모리 초과, 시간 초과를 본다. 프로세스 폭증과 무한 출력은 Docker 쪽 테스트(`judge-image/tests`)에만 있다.
- 동시 채점 수 상한. 따로 걸지 않았다. 워커 1개가 한 번에 한 건만 채점하므로 지금은 Job이 동시에 하나만 뜬다.
