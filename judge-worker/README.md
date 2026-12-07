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
| `runner` | 채점 컨테이너 실행. `JudgeRunner` 인터페이스와 `DockerRunner` |
| `judge` | 컨테이너 출력을 제출 판정으로 조립 |
| `publisher` | `result.queue` 발행, 발행 확인 |
| `message` | 큐 메시지 레코드 |

## 테스트

```bash
sh ./gradlew test
```

`DockerRunnerTest`는 실제 채점 이미지를 띄운다. Docker나 `autota/judge-image:local` 이미지가 없으면 건너뛴다. `ContractTest`는 `../contracts`의 스키마와 예시를 읽는다.

## 아직 없는 것

- `KubernetesRunner`. 운영(AKS)에서 채점 Job을 띄우는 실행기는 별도 이슈로 만든다. 지금은 `judge.runner=docker`만 있다.
- 헬스 체크 엔드포인트. K8s에 올릴 때 같이 넣는다.
