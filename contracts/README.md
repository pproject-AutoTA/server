# 큐 메시지 계약

core-api와 judge-worker·lint-worker가 만나는 유일한 접점이다. 여기 정의가 원본이고, 각 서비스는 이 정의를 보고 자기 폴더에 record(또는 dataclass)를 복사해 쓴다. 서비스끼리 코드를 import하지 않는다.

## 원칙

- 필드는 **추가만** 한다. 새 필드는 선택값으로 둔다. 삭제·이름 변경은 A·B 합의 후 별도 PR(git-convention §2).
- 소비자는 **모르는 필드를 무시**한다. 스키마의 `additionalProperties`는 열어 둔다.
- 이름은 camelCase(API 명세와 같음). 시각은 ISO-8601 UTC(`2026-11-20T06:08:04Z`). ID는 정수.
- 큐는 at-least-once다. 메시지의 멱등 키는 `submissionId`(코드 실행 메시지는 `runId`)이고, core-api는 메시지 종류별로 아래 규칙으로 중복을 거른다.
- 스키마는 JSON Schema 2020-12. 예시는 `examples/`에 있고 스키마를 통과해야 한다.

## 큐 구성

| 큐 | 타입 | 넣는 쪽 | 꺼내는 쪽 | 메시지 |
| --- | --- | --- | --- | --- |
| `judge.queue` | quorum, `delivery-limit` 3, DLX → `judge.dlq` | core-api | judge-worker | `JudgeRequest` |
| `lint.queue` | quorum, `delivery-limit` 3, DLX → `lint.dlq` | core-api | lint-worker (S1) | `LintRequest` |
| `result.queue` | quorum, `delivery-limit` 3, DLX → `result.dlq` | judge-worker, lint-worker | core-api | `JudgeStarted`, `JudgeResult`, `LintResult` |
| `judge.dlq` | quorum | 브로커(dead letter) | core-api | 한도 초과한 `JudgeRequest` |
| `lint.dlq`, `result.dlq` | quorum | 브로커 | 소비 안 함. 관리 UI에서 확인 | |
| `run.queue` | quorum, `delivery-limit` 1, `message-ttl` 60초, DLX 없음 | core-api | judge-worker | `RunRequest` |
| `run.result.queue` | quorum, `delivery-limit` 3, `message-ttl` 5분, DLX 없음 | judge-worker | core-api | `RunStarted`, `RunResult` |

- 발행은 기본 exchange에 라우팅 키 = 큐 이름. dead letter는 `autota.dlx`(direct) → 각 `*.dlq`.
- quorum 큐의 dead letter 기본 전략 `at-most-once`는 전달 중 메시지를 잃을 수 있다. `judge.queue`·`lint.queue`는 `x-dead-letter-strategy=at-least-once`, `x-overflow=reject-publish`로 선언한다(둘 다 필요. `stream_queue` 피처 플래그가 켜져 있어야 한다).
- 메시지 속성: `content_type=application/json`, `delivery_mode=2`(persistent), `type`=메시지 이름(`JudgeRequest` 등), `message_id`=UUID.
- `result.queue`는 세 종류가, `run.result.queue`는 두 종류가 섞여 오므로 소비자는 `type` 속성으로 분기한다.
- `run.queue`·`run.result.queue`(코드 실행)는 dead letter 큐를 두지 않는다. 한도나 TTL을 넘긴 메시지는 사라진다. 실행은 성적과 무관하고 다시 누르면 되므로 잃어도 된다. 제출 채점과 큐를 나눈 이유는 아래 "코드 실행"에 있다.
- RabbitMQ **4.3 이상**. 로컬은 평문 5672, 운영은 AMQPS 5671(ADR 0012).

## 메시지

| 이름 | 방향 | 언제 | 스키마 |
| --- | --- | --- | --- |
| `JudgeRequest` | core-api → judge-worker | 제출 저장 직후 | [judge-request.schema.json](judge-request.schema.json) |
| `JudgeStarted` | judge-worker → core-api | 채점 컨테이너를 띄우기 직전 | [judge-started.schema.json](judge-started.schema.json) |
| `JudgeResult` | judge-worker → core-api | 전 케이스 실행 완료(`DONE`) 또는 마지막 시도 실패(`FAILED`) | [judge-result.schema.json](judge-result.schema.json) |
| `LintRequest` | core-api → lint-worker | 제출 저장 직후 (S1) | [lint-request.schema.json](lint-request.schema.json) |
| `LintResult` | lint-worker → core-api | 검사 완료 (S1) | [lint-result.schema.json](lint-result.schema.json) |
| `RunRequest` | core-api → judge-worker | 코드 실행 요청 저장 직후 (SUB-08) | [run-request.schema.json](run-request.schema.json) |
| `RunStarted` | judge-worker → core-api | 실행 컨테이너를 띄우기 직전 | [run-started.schema.json](run-started.schema.json) |
| `RunResult` | judge-worker → core-api | 전 케이스 실행 완료(`DONE`) 또는 실행 실패(`FAILED`) | [run-result.schema.json](run-result.schema.json) |

### 판정 규칙 (JudgeResult)

- 케이스 verdict: `AC` `WA` `TLE` `MLE` `RE` `SKIPPED`. 정상이면 모든 케이스를 끝까지 실행한다(부분 점수 S2 때문). 출력 비교 규칙은 기획서 6절(줄 끝 공백·마지막 개행 무시).
- 컨테이너가 도중에 죽으면 실행 중이던 케이스는 종료 원인대로 판정하고(OOMKilled → `MLE`, 그 외 → `RE`), 뒤 케이스는 모두 `SKIPPED`다. `SKIPPED`인 케이스에는 `cpuTimeMs`·`memoryKb`·`actualOutput`을 넣지 않는다.
- 제출 verdict: 모두 `AC`면 `AC`, 아니면 `no` 순서로 처음 실패한 케이스의 verdict. `SKIPPED`가 처음 실패일 수는 없다(앞에서 죽었으므로). 혹시 그렇다면 `RE`로 둔다.
- `cpuTimeMs`는 케이스 실행 구간의 CPU 시간(user+sys, ms). ADR 0004대로 컨테이너 cgroup `cpu.stat`의 전후 차이다. `memoryKb`는 케이스 프로세스의 최대 RSS(KB, `wait4`의 `ru_maxrss`). 이 두 값의 측정 방식은 judge-image가 따르고, ADR 0004와 `docs/architecture.md` §4에도 같은 내용을 적는다.
- `actualOutput`은 1KB(1024바이트)에서 자른다. 출력이 1MB를 넘어 끊긴 케이스는 `RE`.
- FLAG는 verdict가 아니다. `LintResult.flagged`로 따로 온다.

### pytest 채점 (`judgeMode: PYTEST`)

교수가 올린 pytest 파일의 테스트 함수 하나가 케이스 하나다(PROB-09, SUB-05). `judgeMode`가 없는 요청은 지금까지처럼 표준 입출력으로 채점한다.

- 요청에는 `publicTestCode`·`hiddenTestCode` 중 하나 이상이 있고, 케이스마다 `name`(함수 이름)과 `isPublic`(어느 파일의 함수인지)이 있다. 필수 필드인 `input`·`expectedOutput`에는 빈 문자열을 싣는다.
- 제출 코드는 `solution.py`가 되고 테스트는 `from solution import ...`로 불러 쓴다. 케이스마다 새 프로세스에서 그 함수 하나만 실행하고, 그 케이스가 속한 테스트 파일만 컨테이너에 둔다.

| verdict | 조건 |
| --- | --- |
| `AC` | 테스트가 통과 |
| `WA` | 단언 실패(`assert`, `pytest.fail`, `pytest.raises` 불일치) |
| `RE` | 그 밖의 예외, import·문법 오류, 일부라도 건너뜀(skip·xfail), 테스트 도중 프로세스 종료 |
| `TLE` `MLE` `SKIPPED` | 기존 방식과 같다 |

- `actualOutput`은 실패 메시지 앞 1KB이고, 통과하면 빈 문자열이다. 학생 코드가 출력한 글자는 싣지 않는다.
- `tamperSuspected`: 통과한 첫 케이스를 한 번 더 실행하면서 테스트가 끝난 뒤 반드시 실패시킨다. 그래도 통과로 나오면 `true`다. 통과한 케이스가 없으면 확인하지 않고 `false`다. 판정은 바꾸지 않으며 교수만 본다. 테스트와 학생 코드가 한 프로세스라 모든 조작을 잡지는 못한다(`__eq__`가 항상 참인 객체를 돌려주는 코드 등).
- 테스트 하나에 pytest가 새로 떠서 CPU 시간 약 0.5초와 메모리 약 36MB가 기본으로 든다. core-api는 pytest 문제의 제한을 2000ms·128MB 이상으로 받는다.
- `RunRequest`(코드 실행)에는 PYTEST가 없다.
- **pytest를 아는 judge-worker와 judge-image를 먼저 배포하고 core-api를 나중에 배포한다.** 모르는 워커가 PYTEST 요청을 받으면 빈 입력과 빈 기대 출력으로 채점해, 함수만 정의한 제출이 모두 `AC`가 된다. 되돌릴 때는 core-api를 먼저 되돌린다. 그 전에 등록된 pytest 문제를 지우거나 마감한다. 옛 core-api는 그 문제를 입출력 비교로 보내서 같은 일이 생긴다.

### 메시지 크기

`JudgeRequest`는 테스트케이스 입력·기대 출력을 그대로 담는다(워커는 DB에 접근하지 않는다). RabbitMQ 4.x의 기본 `max_message_size`는 16 MiB다. core-api는 문제 등록(PROB-02) 때 테스트케이스 입력·기대 출력 합계를 **8 MB 이하**로 제한한다 **(제안. API 명세에 없는 검증이라 A가 확정)**.

### 실패 처리 (judge-worker)

학생 코드 때문에 생기는 문제(RE·TLE·MLE·출력 초과)는 실패가 아니라 정상 `DONE` 결과다. 아래는 **채점 자체가 안 된 경우**(컨테이너 생성 실패, 이미지 없음, Job 스케줄 실패, 런너 예외)다.

1. 시도 횟수는 메시지 헤더 `x-delivery-count`(실패한 전달 횟수. 재전달되는 메시지에 항상 붙는다)로 안다. `attempt = x-delivery-count + 1`이고, 헤더가 없으면 첫 시도(1)다. 헤더가 없는데 `redelivered` 플래그가 true면 횟수를 알 수 없으므로 재시도하지 않고 바로 3번으로 간다(무한 재시도보다 실패가 낫다).
2. 시도가 **4회 미만**이면 **`basic.reject(requeue=true)`**로 바로 돌려보낸다. `basic.nack`는 쓰지 않는다. quorum 큐 문서의 표에서 `basic.reject`는 `delivery-count`를 올리고 `basic.nack`는 올리지 않는다. nack로 돌려보내면 한도가 영영 걸리지 않는다. 대기는 넣지 않는다. prefetch 1인 워커가 자는 동안 다른 제출이 막히고, 인프라 실패는 몇 초 기다린다고 풀리지 않는다(Job 스케줄 대기는 이미 60초).
3. **4회째**(`x-delivery-count` = 3)면 `JudgeResult`를 `status=FAILED`, `attempt=4`, `error`를 담아 `result.queue`에 발행하고 ack한다. 실패 이력은 이 메시지로 남는다(ERD `judge_failures`).
4. 브로커의 `delivery-limit` 3은 2차 안전장치다. 재전달이 3회를 넘으면(즉 4회째 전달도 실패하면) 브로커가 `judge.dlq`로 보낸다. 워커가 3번을 하기 전에 죽은 경우(연결 끊김도 `delivery-count`에 집계된다)가 여기 걸린다. core-api가 `judge.dlq`를 소비해 `FAILED`로 바꾸고, `reason`은 `x-first-death-reason`(`delivery_limit`), `retry_count`는 `x-death`의 정보로 채운다.

워커의 4회 상한과 브로커 한도 3은 같은 카운터(`delivery-count`)를 보므로 서로 어긋나지 않는다. 4.3 이전 버전은 한도 기준이 달라 이 설계가 맞지 않는다. 4.3 이상을 전제로 한다.

### 멱등 규칙 (core-api)

| 메시지 | 처리 |
| --- | --- |
| `JudgeStarted` | `status = PENDING`일 때만 `RUNNING`으로 바꾼다. 이미 `RUNNING`·`DONE`·`FAILED`면 무시 |
| `JudgeResult` `DONE` | `status`가 `DONE`이 아닐 때만 반영한다(`PENDING`·`RUNNING`·`FAILED` → `DONE`). 케이스 결과는 `UNIQUE (submission_id, testcase_id)`로 중복 삽입을 막는다. `DONE`은 바뀌지 않는다 |
| `JudgeResult` `FAILED` | `status`가 `PENDING`·`RUNNING`일 때만 반영한다 |
| `judge.dlq` 메시지 | `status`가 `PENDING`·`RUNNING`일 때만 `FAILED`로 바꾼다 |
| `LintResult` | `lint_results.submission_id UNIQUE` |

`JudgeStarted`가 `JudgeResult`보다 늦게 와도 위 규칙으로 무시된다. `FAILED` 뒤에 `DONE`이 오는 경우(워커는 끝까지 채점했는데 ack가 유실돼 다른 경로로 먼저 `FAILED`가 된 경우)는 `DONE`이 덮어쓴다. 실제 결과가 있는데 실패로 남기는 것보다 낫다.

### 검사 규칙과 실패 처리 (lint-worker)

태그를 뽑는 규칙은 `lint-worker/README.md`에 있다(기획서 7절은 설계 배경). 여기에는 보내는 쪽과 받는 쪽이 알아야 할 것만 적는다.

- `banned`는 `DENYLIST`에서만, `allowed`는 `ALLOWLIST`에서만 본다. `required`는 두 방식 모두에서 본다. `required`에 적은 태그는 `ALLOWLIST`에서 허용으로 보므로 `allowed`에 다시 넣지 않아도 된다. `call:eval`·`call:getattr`는 두 방식 모두에서 항상 `BANNED`다. 학생이 같은 이름을 정의해도 풀리지 않는다.
- `ALLOWLIST`의 기본 허용 집합은 `lint-worker/check.py`의 `BASELINE`이다(목록은 `lint-worker/README.md`). 모든 `call:`·`import:` 태그와 `syntax:Recursion`은 들어 있지 않아 `allowed: []`에 `print(1)`이면 `NOT_ALLOWED call:print`다. 정책 설정 화면과 허용 목록 초안은 이 집합을 기준으로 만든다.
- `policy`의 `banned`·`allowed`·`required`에 `null`을 넣으면 안 된다. 빈 목록은 `[]`로 보내거나 키를 뺀다. `null`이나 정규식에 맞지 않는 태그가 하나라도 있으면 읽을 수 없는 메시지로 `lint.dlq`에 가고 결과가 오지 않는다. core-api(Jackson)는 목록 필드를 `[]`로 초기화해서 보낸다.
- `import:` 태그는 하위 모듈까지 일치한다(`import:os`는 `import os.path`에도 걸린다). 근거의 `tag`에는 실제로 쓴 이름(`import:os.path`)이 온다. `from a import x`는 `import:a.x`이므로 `import:os.path` 금지는 `from os import path`에도 걸린다.
- `call:` 태그는 호출의 마지막 이름만 본다(`os.system(...)`은 `call:system`). 괄호 없는 데코레이터(`@staticmethod`)도 그 이름의 호출이다. `call:os.system`처럼 점이 든 태그는 어떤 호출과도 일치하지 않는다.
- `syntax:` 뒤는 Python 3.12 `ast` 노드 이름이다. lint-worker가 더한 태그가 둘 있다. `syntax:TooDeep`은 중첩이 너무 깊거나, `import`·`from`이라는 글자가 든 줄에 점으로 이은 이름이 101마디를 넘어(주석·문자열 안이어도) 검사하지 못한 코드에 붙는다. 문법 오류(`SKIPPED`)와 달리 실행될 수 있는 코드라서 `status`는 `DONE`, 근거는 `BANNED` `syntax:TooDeep` 하나(`line`·`col`은 `null`)다. `syntax:Recursion`은 함수가 자기 자신을 직접 호출할 때 붙는다(`f` 안의 `f(...)`, 메서드 `f` 안의 `self.f(...)`·`클래스.f(...)`). 상호 재귀와 다른 객체를 거친 메서드 재귀(`self.left.f(...)`)에는 붙지 않는다.
- `findings`는 소스 순서다. 위치가 있는 근거(`BANNED`·`NOT_ALLOWED`)는 100건까지만 담고 넘친 것은 버린다(`flagged`는 그대로 `true`). `MISSING_REQUIRED`는 그 뒤에 모두 붙는다.
- `line`은 1부터, `col`은 0부터 세는 문자 위치다. `snippet`은 그 줄을 200자에서 자른 것이다. 근거의 `tag`도 200자에서 자른다(식별자 길이에는 상한이 없다).
- `code`가 65536자를 넘는 요청은 스키마 위반으로 보고 `basic.reject(requeue=false)`로 버린다.
- 검사 중 예외나 결과 발행 실패는 `basic.reject(requeue=true)`로 되돌린다. 실패를 알리는 결과 메시지는 없다(`LintResult`에 실패 상태가 없다). 재전달이 `delivery-limit` 3을 넘으면 브로커가 `lint.dlq`로 보내고, 그 제출은 `lint_results` 행이 없는 채로 남는다.

### 코드 실행 (RunRequest, RunStarted, RunResult)

학생이 제출하기 전에 코드를 공개 테스트케이스로 돌려 보는 기능이다(SUB-08). 제출 채점과 같은 워커, 같은 채점 이미지를 쓰고 아래만 다르다.

- **멱등 키는 `runId`다.** `submissionId`와 번호가 따로 돈다.
- **공개 테스트케이스만 싣는다.** `RunResult.cases[].stderr`(표준 에러 마지막 4KB)가 학생에게 그대로 가기 때문이다. 비공개 케이스를 실으면 입력이 에러 메시지로 샌다. 같은 이유로 `JudgeResult`에는 `stderr`를 싣지 않는다.
- **큐를 나눈다.** 실행 요청이 몰려도 제출 채점이 밀리지 않게 한다. judge-worker는 `judge.queue`에 기다리는 제출이 있거나 채점 중이면 실행을 시작하지 않는다. 한 워커는 컨테이너를 한 번에 하나만 띄운다. 그래서 실행은 한 건씩 차례로 돌고, 한꺼번에 몰리면 뒤의 요청은 60초 안에 시작하지 못해 `FAILED`가 된다.
- **재시도하지 않는다.** 실행 자체가 실패하면 `RunResult`를 `status=FAILED`로 한 번 보내고 ack한다. 형식이 틀린 요청은 `basic.reject(requeue=false)`로 버린다.
- **시작은 60초 안에 한다.** `run.queue`의 `message-ttl`과 워커가 `requestedAt`에서 이만큼 지난 요청을 버리는 시간이 60초다. core-api는 여유 5초를 더해 65초가 지나도록 `RunStarted`가 없는 실행을 `FAILED`로 돌린다. 이 값들은 같이 바꾼다.
- **시작한 실행은 끝까지 기다린다.** core-api는 `RunStarted`를 반영한 때부터 케이스 수 × (시간 제한 × 3 + 2초) + 100초가 지나도록 결과가 없을 때만 `FAILED`로 돌린다. 워커가 컨테이너에 거는 상한보다 길다. 시작 대기와 한 기준으로 묶으면, 늦게 시작한 실행이 도는 중에 실패로 보였다가 결과가 온 뒤 `DONE`으로 바뀐다.
- **전체 판정이 없다.** 케이스별 verdict만 있다. 케이스 판정 규칙과 `SKIPPED` 처리는 `JudgeResult`와 같다.
- core-api의 멱등 규칙은 제출과 같다. `RunStarted`는 `PENDING`일 때만 `RUNNING`으로, `RunResult DONE`은 `DONE`이 아닐 때만(시간 초과로 `FAILED`가 된 뒤에도), `RunResult FAILED`는 `PENDING`·`RUNNING`일 때만 반영한다. 없는 실행(하루가 지나 지워진 것 포함)의 메시지는 버린다.

### 소비자 공통

- 수동 ack. 결과를 DB에 반영(또는 큐에 발행)한 뒤 ack한다.
- judge-worker는 prefetch 1(채점은 한 번에 하나). 처리량은 워커 수로 늘린다.
- 파싱 실패(스키마 위반)는 재시도해도 소용없으므로 `basic.reject(requeue=false)`로 바로 dead letter 보낸다.

## 구현 메모

- **큐·exchange 선언은 서비스가 하지 않는다.** 로컬 compose와 `infra/ec2`의 RabbitMQ에 definitions 파일로 미리 만든다. 서비스마다 선언하면 인자(`x-queue-type`, `x-delivery-limit` 등)가 하나라도 다를 때 `PRECONDITION_FAILED`로 채널이 닫힌다.
- **Spring AMQP(core-api, judge-worker):** 기본 `Jackson2JsonMessageConverter`는 `__TypeId__` 헤더로 타입을 고르는데 이 계약은 AMQP `type` 속성을 쓴다. 발행 시 `MessageProperties.setType`을 넣고, `result.queue` 소비자는 `Message`로 받아 `type`으로 분기한 뒤 직접 역직렬화한다. Jackson은 `FAIL_ON_UNKNOWN_PROPERTIES=false`(모르는 필드 무시), 시각은 ISO-8601 문자열(`WRITE_DATES_AS_TIMESTAMPS=false`)로 둔다.
- **pika(lint-worker):** `properties.type`, `properties.content_type`, `delivery_mode=2`를 넣는다.
- **길이 단위:** 스키마의 `maxLength`는 문자 수다. 64KB(코드)·1KB(출력) 같은 바이트 상한은 보내는 쪽이 바이트로 자르거나 검사한다. 바이트 수는 문자 수 이상이므로 스키마 검증은 보조다.
- 스키마 검증은 테스트에서 쓴다(Java `networknt/json-schema-validator`, Python `jsonschema`, 둘 다 2020-12 지원). 런타임 검증은 선택.

## 예시 검증

```bash
pip install jsonschema
python -c "import json,jsonschema,sys; s=json.load(open('contracts/judge-result.schema.json')); jsonschema.validate(json.load(open('contracts/examples/judge-result-done.json')), s); print('ok')"
```

## 변경 절차

1. 이 폴더의 스키마·예시를 고치는 `docs(contract)` 커밋을 먼저 만든다.
2. 같은 PR에서 보내는 쪽과 받는 쪽 코드를 둘 다 고친다.
3. 상대 담당이 리뷰한다.
