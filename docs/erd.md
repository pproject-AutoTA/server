# ERD

core-api가 쓰는 PostgreSQL 스키마 초안. 기획서 v0.6, 기능 명세서 v0.4, API 명세서 V1의 용어(수업 → 과제 → 문제 → 테스트케이스, 제출 → 결과 → 점수)를 그대로 테이블로 옮겼다. `sql/`과 엔티티는 A 영역이라 이 문서는 **B가 쓴 초안**이고 A가 확정한다. 확정 전 항목은 **(미정)**으로 표시했다.

Must 범위의 테이블을 먼저 두고, Should(S1~S4)에서 쓰는 테이블은 따로 묶었다. Must 단계에서는 Should 테이블을 만들지 않아도 된다.

## 1. 관계도

```mermaid
erDiagram
    users ||--o{ courses : "개설"
    users ||--o{ enrollments : "참여"
    courses ||--o{ enrollments : ""
    courses ||--o{ assignments : ""
    assignments ||--o{ problems : ""
    problems ||--o{ testcase_groups : ""
    testcase_groups ||--o{ testcases : ""
    problems ||--o{ submissions : ""
    users ||--o{ submissions : "제출"
    submissions ||--o{ submission_case_results : ""
    testcases ||--o{ submission_case_results : ""
    submissions ||--o| judge_failures : ""
    problems ||--o{ runs : ""
    users ||--o{ runs : "실행"
    runs ||--o{ run_case_results : ""
    problems ||--o| lint_policies : "S1"
    lint_policies ||--o{ lint_policy_tags : "S1"
    submissions ||--o| lint_results : "S1"
    lint_results ||--o{ lint_findings : "S1"
    submissions ||--o| scores : "S2·S3"
    scores ||--o{ score_adjustments : "S3"
    problems ||--o{ away_events : "C8"
    problems ||--o{ away_summaries : "C8"

    users {
        bigint id PK
        text email UK
        text password_hash
        text name
        varchar role "STUDENT·PROFESSOR·ADMIN"
        text student_no "학생만"
    }
    courses {
        bigint id PK
        bigint professor_id FK
        text name
        text semester
        varchar join_code UK
    }
    enrollments {
        bigint id PK
        bigint course_id FK
        bigint student_id FK
    }
    assignments {
        bigint id PK
        bigint course_id FK
        text title
        timestamptz due_at
        numeric late_penalty_rate "C1"
        timestamptz score_release_at "RES-05"
        boolean fullscreen_required "C8"
        boolean paste_blocked "C8"
        boolean activity_logged "S6"
    }
    problems {
        bigint id PK
        bigint assignment_id FK
        text title
        int cpu_time_limit_ms
        int memory_limit_mb
        varchar judge_mode "STDIO·PYTEST"
        text public_test_code "PYTEST"
        text hidden_test_code "PYTEST"
        boolean allow_resubmit
        varchar status "PUBLISHED·DRAFT(C7)"
    }
    testcase_groups {
        bigint id PK
        bigint problem_id FK
        numeric score
        varchar scoring_mode "RATIO·ALL_OR_NOTHING"
    }
    testcases {
        bigint id PK
        bigint problem_id FK
        bigint group_id FK
        text input
        text expected_output
        text name "PYTEST"
        boolean is_public
    }
    submissions {
        bigint id PK
        bigint problem_id FK
        bigint student_id FK
        text code
        varchar status "PENDING·RUNNING·DONE·FAILED"
        varchar verdict "AC·WA·TLE·MLE·RE"
        boolean tamper_suspected "PYTEST"
        timestamptz submitted_at
    }
    submission_case_results {
        bigint id PK
        bigint submission_id FK
        bigint testcase_id FK
        varchar verdict
        int cpu_time_ms
        int memory_kb
        text actual_output "1KB까지"
    }
    judge_failures {
        bigint id PK
        bigint submission_id FK
        int retry_count
        text reason
    }
    lint_policies {
        bigint id PK
        bigint problem_id FK
        varchar mode "DENYLIST·ALLOWLIST"
    }
    lint_policy_tags {
        bigint id PK
        bigint policy_id FK
        varchar kind "BANNED·ALLOWED·REQUIRED"
        text tag
    }
    lint_results {
        bigint id PK
        bigint submission_id FK
        boolean flagged
    }
    lint_findings {
        bigint id PK
        bigint lint_result_id FK
        text tag
        int line
    }
    scores {
        bigint id PK
        bigint submission_id FK
        numeric auto_score
        numeric final_score
    }
    score_adjustments {
        bigint id PK
        bigint score_id FK
        numeric before_score
        numeric after_score
        text reason
    }
    away_events {
        bigint id PK
        bigint problem_id FK
        bigint student_id FK
        varchar type "이탈 3종·RETURN"
        timestamptz occurred_at
    }
    away_summaries {
        bigint id PK
        bigint problem_id FK
        bigint student_id FK
        timestamptz last_away_at
    }
```

## 2. 공통 규칙 (제안, A 확정)

| 항목 | 규칙 |
| --- | --- |
| 이름 | 테이블·컬럼 모두 `snake_case`, 테이블은 복수형 |
| PK | `bigint generated always as identity` |
| 시각 | `timestamptz`. 모든 테이블에 `created_at` 기본 `now()` |
| 열거형 | PostgreSQL enum 대신 `varchar` + `CHECK`. 값을 추가할 때 마이그레이션이 단순하다 **(미정)** |
| 삭제 | soft delete 없음. 부모 삭제는 `RESTRICT`. 제출의 자식 중 결과성 테이블(`submission_case_results`, `judge_failures`, `lint_results`, `lint_findings`)은 `CASCADE`, 점수(`scores`, `score_adjustments`)는 `RESTRICT` |
| 점수 | `numeric(5,2)`. 소수 둘째 자리 반올림은 애플리케이션에서 |
| 입력 검증 | 길이·범위(제목 1~100자, 시간 100~10000 ms, 메모리 32~512 MB, 학기 `YYYY-N`)는 API 400 검증으로 막는다. DB에는 NOT NULL과 UNIQUE만 둔다 |

### API 필드와 컬럼 이름이 다른 곳

| API | 컬럼 | 이유 |
| --- | --- | --- |
| `timeLimitMs` | `problems.cpu_time_limit_ms` | CPU 시간 기준임을 컬럼 이름에 남긴다(ADR 0004) |
| `resubmitAllowed` | `problems.allow_resubmit` | |
| `executionTimeMs` | `submissions.cpu_time_ms` | 위와 같음 |
| `passedCount` | `submissions.passed_count` | |
| `hiddenPassed` | `submissions.hidden_passed_count` | |
| `hiddenTotal`, `totalCount` | 컬럼 없음 | `testcases`에서 센다 |
| `failedAt` (ADMIN-02) | `judge_failures.failed_at` | |

그 외 API의 camelCase는 같은 이름의 snake_case 컬럼이다(`dueAt` → `due_at`).

## 3. Must 테이블

### users

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| email | text | UNIQUE, NOT NULL | 로그인 ID |
| password_hash | text | NOT NULL | bcrypt |
| name | text | NOT NULL | |
| role | varchar(16) | NOT NULL, CHECK | `STUDENT` `PROFESSOR` `ADMIN` |
| student_no | text | NULL | 학번. 학생만 |

회원가입이 없어서(C3 전까지) 행은 `sql/seed.sql`로만 생긴다. seed에는 가짜 계정만 넣는다. 로그인 3종은 같은 테이블에서 `role`을 대조한다. 역할 불일치는 `AUTH-003`.

### courses

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| professor_id | bigint | FK users, NOT NULL | |
| name | text | NOT NULL | |
| semester | text | NOT NULL | `YYYY-N`. 예: `2026-2` |
| join_code | varchar(16) | UNIQUE, NOT NULL | 전체 수업에서 고유. 예: `DS-7K92-QX`. C5 재발급은 이 값을 덮어쓴다 |

응답의 `studentCount`는 `enrollments`를 센다.

### enrollments

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| course_id | bigint | FK courses, NOT NULL | |
| student_id | bigint | FK users, NOT NULL | |

`UNIQUE (course_id, student_id)`. 이미 참여면 409(COURSE-02). 참여 시각은 공통 `created_at`이다.

### assignments

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| course_id | bigint | FK courses, NOT NULL | |
| title | text | NOT NULL | |
| due_at | timestamptz | NOT NULL | 마감. 이후 제출은 409(SUB-01) |
| late_penalty_rate | numeric(5,2) | NULL | C1. 값이 있으면 마감 후 제출을 받고 감점 |
| score_release_at | timestamptz | NULL | RES-05. 이 시각부터 학생에게 점수 공개. 즉시 공개는 `now()`. 마감 뒤이고 현재 이후인 시각만 받는다 |
| fullscreen_required | boolean | NOT NULL, 기본 false | C8(PROC-01). 전체화면 필수 |
| paste_blocked | boolean | NOT NULL, 기본 false | C8(PROC-01). 붙여넣기 차단 |
| activity_logged | boolean | NOT NULL, 기본 false | S6(PROC-01). 과정 기록 수집 |

예약 공개는 스케줄러 없이, 조회할 때 `score_release_at <= now()`이면 공개된 것으로 본다. 공개 뒤에는 그때그때의 성적(`final_score`가 있으면 그 값, 없으면 `auto_score`)을 보여 주고 따로 저장하지 않으므로, 공개 뒤의 조정도 바로 반영된다. 공개 시각이 되기 전에는 바꿀 수 있고 공개된 뒤에는 바꿀 수 없다.

### problems

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| assignment_id | bigint | FK assignments, NOT NULL | |
| title | text | NOT NULL | |
| description | text | NOT NULL | |
| input_format | text | NOT NULL | API 필수 |
| output_format | text | NOT NULL | API 필수 |
| cpu_time_limit_ms | int | NOT NULL | CPU 시간 기준(ADR 0004). API `timeLimitMs` |
| memory_limit_mb | int | NOT NULL | |
| judge_mode | varchar(16) | NOT NULL DEFAULT 'STDIO', CHECK | 채점 방식(PROB-09). `STDIO`(입출력 비교) `PYTEST` |
| public_test_code | text | NULL | `PYTEST`의 공개 테스트 파일. 학생에게 보인다. 64KB 이하 |
| hidden_test_code | text | NULL | `PYTEST`의 비공개 테스트 파일. 학생에게 내리지 않는다. 64KB 이하 |
| allow_resubmit | boolean | NOT NULL DEFAULT true | false면 두 번째 제출 409 |
| status | varchar(16) | NOT NULL, CHECK | `PUBLISHED`. C7에서 `DRAFT` 추가 |
| order_no | int | NOT NULL | 과제 안 표시 순서 |

### testcase_groups

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| problem_id | bigint | FK problems, NOT NULL | |
| name | text | NULL | |
| score | numeric(5,2) | NOT NULL | 그룹 배점. 합이 문제 배점 |
| scoring_mode | varchar(16) | NOT NULL, CHECK | `RATIO`(통과 비율) `ALL_OR_NOTHING`(전체 통과) |
| order_no | int | NOT NULL | |

`UNIQUE (id, problem_id)`. 아래 testcases의 복합 FK가 참조한다.

Must의 문제 등록 API에는 그룹 입력이 없다. 등록 시 그룹 1개(배점 100, `RATIO`)를 서버가 만들어 모든 케이스를 넣는다(PROB-05). S2에서 교수가 나눈다. 처음부터 테이블을 두는 이유는 나중에 넣으면 테스트케이스와 조회 로직을 함께 고쳐야 하기 때문이다(기획서 5절).

### testcases

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| problem_id | bigint | FK problems, NOT NULL | 그룹을 거치지 않고 바로 조회하려고 중복 보유 |
| group_id | bigint | FK testcase_groups, NOT NULL | |
| input | text | NOT NULL | `PYTEST` 케이스는 빈 문자열. API는 `null` |
| expected_output | text | NOT NULL | 위와 같음 |
| name | text | NULL | `PYTEST` 케이스의 테스트 함수 이름. 이 값이 있으면 `PYTEST` 케이스다 |
| is_public | boolean | NOT NULL | 비공개는 학생에게 통과 개수만 |
| order_no | int | NOT NULL | 응답의 `testcases[].no` |

`UNIQUE (problem_id, order_no)`. `problem_id`가 그룹의 문제와 어긋나지 않도록 `FOREIGN KEY (group_id, problem_id) REFERENCES testcase_groups (id, problem_id)`를 건다. 케이스 1건 이상은 API 검증으로 막는다. 제출이 생긴 문제의 케이스 수정은 C7 범위 밖.

`PYTEST` 문제의 케이스는 core-api가 등록할 때 두 테스트 파일의 최상위 `test_` 함수에서 만든다. 함수 하나가 케이스 하나다. 번호는 공개 파일이 먼저이고 파일 안에서는 정의 순서다. 공개 파일과 비공개 파일에 같은 이름의 함수가 있어도 된다. `input`·`expected_output`을 NULL 허용으로 바꾸지 않은 이유는 운영의 `ddl-auto: update`가 이미 있는 컬럼의 NOT NULL을 풀지 못해서다.

### submissions

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | 큐 메시지의 `submission_id` |
| problem_id | bigint | FK problems, NOT NULL | |
| student_id | bigint | FK users, NOT NULL | |
| code | text | NOT NULL, CHECK `octet_length(code) <= 65536` | 64KB 상한(SUBMISSION-004) |
| status | varchar(16) | NOT NULL, CHECK | `PENDING` `RUNNING` `DONE` `FAILED`. API와 같은 값 |
| verdict | varchar(8) | NULL, CHECK | `AC` `WA` `TLE` `MLE` `RE`. `DONE`일 때만 |
| cpu_time_ms | int | NULL | 케이스 중 최댓값. API `executionTimeMs` |
| memory_kb | int | NULL | 케이스 중 최댓값 |
| passed_count | int | NULL | 통과 케이스 수. 목록 화면용 요약값 |
| hidden_passed_count | int | NULL | 비공개 케이스 통과 수 |
| tamper_suspected | boolean | NULL | 테스트 변조 의심(SUB-05, `JudgeResult.tamperSuspected`). pytest 채점이 끝난 제출에만 있다. 워커가 확인하지 못했으면 NULL |
| submitted_at | timestamptz | NOT NULL | |
| judged_at | timestamptz | NULL | `DONE`이면 워커가 채점을 끝낸 시각(`JudgeResult.judgedAt`), `FAILED`면 core-api가 실패를 반영한 시각 |
| activity_opened_at | timestamptz | NULL | S6(PROC-04). 과정 기록. 문제를 연 시각. 학생 기기의 시계 기준 |
| activity_active_ms | bigint | NULL | 과정 기록. 입력이 있었던 시간 합(ms) |
| activity_inserted_chars | int | NULL | 과정 기록. 타이핑으로 넣은 글자 수 |
| activity_deleted_chars | int | NULL | 과정 기록. 지운 글자 수 |
| activity_max_insert_chars | int | NULL | 과정 기록. 한 번의 입력으로 들어온 최대 글자 수 |
| activity_paste_attempts | int | NULL | 과정 기록. 붙여넣기·끌어다 놓기 시도 횟수 |
| activity_pasted_chars | int | NULL | 과정 기록. 붙여넣기로 실제 들어간 글자 수 |
| activity_final_code_length | int | NULL | 과정 기록. 브라우저가 센 `code`의 글자 수 |

인덱스 `(problem_id, student_id, submitted_at DESC)`. 제출 이력(RES-01)과 "성적 대상 = 마지막 제출" 조회가 이 인덱스를 탄다. 성적 대상 여부는 컬럼으로 두지 않고 최신 행으로 계산한다 **(미정: 조회가 복잡하면 `is_latest` 컬럼 추가)**.

`RUNNING`은 judge-worker가 채점 컨테이너를 띄우기 직전 `result.queue`로 보내는 `JudgeStarted`로 바꾼다. `PENDING`일 때만 전이하고, 늦게 오면 무시한다. 상태 전이 규칙 전체는 `contracts/README.md`의 멱등 표를 따른다.

`activity_*` 여덟 컬럼은 제출 요청의 `activity`(PROC-04)다. 제출 하나에 한 묶음이고 제출과 같이 저장해야 해서 테이블을 따로 두지 않았다. 과제의 `activity_logged`가 켜져 있고 요청의 여덟 값을 모두 읽을 수 있을 때만 채운다. 그 밖에는 여덟 컬럼이 모두 NULL이다. 값이 빠졌거나 형식이 틀려도 제출은 받고 기록만 버린다. 학생 브라우저가 보고한 값이라 판정과 점수에 쓰지 않고, 채점 요청 메시지에도 싣지 않는다.

의심 라벨(PROC-05)은 저장하지 않고, 조회(PROC-06, RES-03)할 때 `code`와 `activity_*`로 계산한다. 임계값이 샘플 제출로 정하기 전의 임시값이라, 저장해 두면 값을 바꿀 때마다 다시 계산해야 하기 때문이다. 임계값은 `application.yml`의 `suspicion.*`에 있다. 과제의 `activity_logged`가 꺼져 있으면 라벨을 붙이지 않는다.

| 라벨 | 붙는 조건 |
| --- | --- |
| `NO_LOG` | 기록이 없다(여덟 컬럼이 NULL). 또는 `activity_final_code_length`가 `code`의 글자 수와 다르다. 줄바꿈을 `\n`으로 맞춘 글자 수와 같으면 맞는 것으로 본다 |
| `BULK_INSERT` | `activity_max_insert_chars`나 `activity_pasted_chars`가 코드 글자 수의 `bulk-insert-ratio` 이상 |
| `LOW_EDIT` | `activity_deleted_chars`와, `activity_inserted_chars`와 코드 글자 수의 차이가 모두 코드 글자 수의 `low-edit-ratio` 이하 |
| `TOO_FAST` | 코드 글자 수를 `activity_active_ms`로 나눈 속도가 분당 `too-fast-chars-per-minute`자 초과 |

화면 이탈 라벨(`AWAY`)은 아직 없다. 테스트 변조 의심(`tamper_suspected`)은 라벨이 아니라 채점 결과다. 과정 기록 수집 설정과 상관없이 교수에게만 보여 준다.

FLAG는 `verdict` 값이 아니다. 기획서대로 판정과 분리해 `lint_results.flagged`에 둔다. 역할 분담 문서의 Verdict 목록에는 FLAG가 들어 있어 contracts 정의 때 맞춘다.

### submission_case_results

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| submission_id | bigint | FK submissions ON DELETE CASCADE, NOT NULL | |
| testcase_id | bigint | FK testcases, NOT NULL | |
| verdict | varchar(8) | NOT NULL, CHECK | `AC` `WA` `TLE` `MLE` `RE` `SKIPPED`. `SKIPPED`는 앞 케이스에서 컨테이너가 죽어 실행하지 못한 케이스(contracts). 이때 측정값 두 컬럼은 NULL |
| cpu_time_ms | int | NULL | API `timeMs` |
| memory_kb | int | NULL | |
| actual_output | text | NULL | 학생의 실제 출력. API가 1KB까지 돌려주므로 저장도 1KB에서 자른다 |

`UNIQUE (submission_id, testcase_id)`. 비공개 케이스 행도 저장한다. 마감 전에는 API가 개수만 내려주고, 마감 후에는 행을 그대로 내려준다(RES-02).

### judge_failures

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| submission_id | bigint | FK submissions ON DELETE CASCADE, UNIQUE, NOT NULL | 최종 실패한 제출당 한 행 |
| retry_count | int | NOT NULL | 재시도 횟수. API `retryCount` |
| reason | text | NOT NULL | `JudgeResult.error`의 `code: message`. dead letter 경로면 `delivery_limit`. 학생 코드의 RE는 제외 |
| failed_at | timestamptz | NOT NULL | 최종 실패 시각 |

ADMIN-02 응답(`submissionId, problemId, failedAt, reason, retryCount`)과 1:1이라 집계가 필요 없다. 시도별 이력이 필요해지면 행을 시도마다 두고 API에서 집계한다. SUB-02 규칙대로 3회 재시도 후 `submissions.status = FAILED`가 되면서 이 행이 생긴다. 경로는 둘이다. judge-worker가 4회째 시도에서 `JudgeResult status=FAILED`를 보내면 core-api가 `error`를 `reason`에, `attempt - 1`을 `retry_count`에 적는다. 워커가 죽어 브로커 `delivery-limit`에 걸리면 core-api의 `judge.dlq` 소비자가 `reason`에 `x-first-death-reason`(`delivery_limit`)을, `retry_count`에 `x-delivery-count - 1`을 적는다(`contracts/README.md`). 전달 4회가 재시도 3회라 워커 경로의 `attempt - 1`과 같은 기준이고, 헤더가 없으면 0이다. core-api가 반영하지 못해 `judge.dlq`로 되돌리면 같은 헤더가 더 오르므로 3을 넘는 값은 3으로 적는다. 실패로 남은 제출에 `JudgeResult status=DONE`이 뒤늦게 오면 `DONE`으로 덮어쓰면서 이 행을 지운다.

### runs

제출 전 코드 실행 한 건(SUB-08). 성적·제출 이력과 무관해 `submissions`와 나눈다. 코드는 저장하지 않는다(큐 메시지에만 싣는다).

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | 큐 메시지의 `runId` |
| problem_id | bigint | NOT NULL | 다른 도메인이라 FK를 걸지 않고 id만 둔다 |
| student_id | bigint | NOT NULL | 위와 같다 |
| status | varchar(16) | NOT NULL, CHECK | `PENDING` `RUNNING` `DONE` `FAILED`. `FAILED`는 실행 시스템의 실패이고 학생 코드의 에러가 아니다 |
| requested_at | timestamptz | NOT NULL | 서버 수신 시각. 요청 간격(5초)과 시작 대기(65초)의 기준 |
| started_at | timestamptz | NULL | `RunStarted`를 반영한 시각(서버 시계). 실행 제한 시간의 기준 |
| run_limit_seconds | int | NOT NULL | 시작한 뒤 결과를 기다려 주는 시간. 요청할 때의 공개 케이스 수 × (시간 제한 × 3 + 2초) + 100초 |
| finished_at | timestamptz | NULL | `DONE`이면 `RunResult.finishedAt`, `FAILED`면 실패를 반영한 시각 |

요청한 지 하루가 지난 행은 지운다. 따로 도는 정리 작업은 없고, 실행 요청이 들어올 때 지운다. 65초가 지나도록 시작하지 못했거나, 시작한 뒤 `run_limit_seconds`가 지나도록 끝나지 않은 행은 조회할 때 `FAILED`로 바꾼다.

### run_case_results

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| id | bigint | PK | |
| run_id | bigint | FK runs ON DELETE CASCADE, NOT NULL | |
| case_no | int | NOT NULL | 문제 안 케이스 번호(`testcases.order_no`). 입력과 기대 출력은 조회할 때 문제에서 읽는다 |
| verdict | varchar(8) | NOT NULL, CHECK | `submission_case_results.verdict`와 같은 값 |
| cpu_time_ms | int | NULL | API `timeMs` |
| actual_output | text | NULL | 1KB까지 |
| stderr | text | NULL | 표준 에러의 마지막 4KB. API `errorMessage`. 에러 출력이 없으면 NULL |

`UNIQUE (run_id, case_no)`. 공개 케이스만 실행하므로 모든 행이 학생에게 보인다. 실행한 뒤 비공개로 바뀐 케이스의 행은 API가 내리지 않는다. 케이스를 번호로만 잇기 때문에, 실행한 뒤 하루 안에 교수가 케이스를 지우거나 순서를 바꾸면 옛 결과가 같은 번호의 새 입력·기대 출력과 함께 보일 수 있다(다시 실행하면 맞는다).

## 4. Should 테이블

### lint_policies, lint_policy_tags (S1)

| 테이블 | 컬럼 | 비고 |
| --- | --- | --- |
| lint_policies | id, problem_id FK UNIQUE, mode | 문제당 하나. `DENYLIST`(기본) `ALLOWLIST` |
| lint_policy_tags | id, policy_id FK, kind, tag | `kind`: `BANNED` `ALLOWED` `REQUIRED`. `UNIQUE (policy_id, kind, tag)` |

`call:eval`, `call:getattr`는 lint-worker가 항상 금지 목록에 더한다(contracts). 행으로 저장하지 않는다.

### lint_results, lint_findings (S1)

| 테이블 | 컬럼 | 비고 |
| --- | --- | --- |
| lint_results | id, submission_id FK CASCADE UNIQUE, status, flagged, checked_at | 제출당 하나. `status`: `DONE` `SKIPPED`(파싱 불가, 이때 `flagged = false`). Must에서는 행이 없고 API의 `flagged`는 항상 `false` |
| lint_findings | id, lint_result_id FK CASCADE, kind, tag, line, col, snippet | `kind`: `BANNED` `NOT_ALLOWED` `MISSING_REQUIRED`. 교수만 본다 |

### scores, score_adjustments (S2·S3)

| 테이블 | 컬럼 | 비고 |
| --- | --- | --- |
| scores | id, submission_id FK RESTRICT UNIQUE, auto_score, final_score | `DONE`이 된 제출마다 한 행. 성적에는 학생의 마지막 제출의 행을 쓴다. `final_score`는 조정 전에는 NULL이고 그때 성적은 `auto_score`다 |
| score_adjustments | id, score_id FK RESTRICT, before_score, after_score, reason NOT NULL, adjusted_by FK users, adjusted_at | 조정마다 한 행. `before_score`는 조정 직전에 성적으로 쓰이던 값(첫 조정이면 `auto_score`). 공개 뒤 수정도 여기 남는다 |

제출 검토(RES-03)와 점수 조정(RES-04)을 먼저 구현하면서 `scores`는 `id, submission_id, auto_score, final_score`만, `score_adjustments`는 전부 만들었다. 점수 공개(RES-05)는 `assignments.score_release_at`만으로 구현해서 `status`·`finalized_by`·`finalized_at`은 만들지 않았다. 제출마다 따로 확정하는 기능이 필요해지면 그때 더한다.

`scores` 행은 `JudgeResult status=DONE`을 반영하는 트랜잭션에서 만든다. `auto_score = 100 × 통과 케이스 수 / 전체 케이스 수`(소수 둘째 자리 반올림)다. 문제마다 그룹이 1개(배점 100, `RATIO`)인 동안의 계산이고, 그룹 배점(S2)이 생기면 그룹별 합산으로 바꾼다. 조정은 마감이 지난 `DONE` 제출만 받는다. 마감 전에는 재제출로 성적 대상이 바뀔 수 있고, `FAILED`인 제출에는 `scores` 행이 없다.

점수는 과제가 아니라 **문제(제출) 단위**로 저장하고 과제 점수는 합산한다. RES-04의 API가 `PATCH /professor/submissions/{id}/score`라 이 단위가 맞다. C1(지각 제출)을 켜면 조정 뒤에 새 제출이 들어와 성적 대상이 바뀔 수 있다. 그때 조정을 어떻게 옮길지는 C1 착수 때 정한다.

### away_events, away_summaries (C8)

| 테이블 | 컬럼 | 비고 |
| --- | --- | --- |
| away_events | id, problem_id FK, student_id FK users, type, occurred_at | 화면 이탈·복귀 한 건(PROC-08). `type`: `FULLSCREEN_EXIT` `TAB_HIDDEN` `WINDOW_BLUR`(이탈), `RETURN`(복귀). `occurred_at`은 서버가 요청을 받은 시각 |
| away_summaries | id, problem_id FK, student_id FK users, last_away_at | 학생·문제당 한 행. `UNIQUE (problem_id, student_id)`. `last_away_at`은 저장하지 않은 이탈까지 반영한 마지막 이탈 시각 |

이탈 기록은 제출에 묶지 않고 학생·문제 기준으로 쌓는다. 제출하지 않은 학생의 기록도 보여야 하기 때문이다. 과제의 `fullscreen_required`나 `activity_logged`가 켜져 있고 마감 전(`due_at`과 같은 시각까지)일 때만 저장한다.

저장 규칙은 셋이다. 직전 이탈과 1초 안에 온 이탈은 저장하지 않는다(먼저 온 것이 남는다. 사이에 복귀가 있었으면 합치지 않는다). 이탈은 학생·문제당 100건까지 저장하고, 넘은 이탈은 `away_summaries.last_away_at`에만 반영한다. 복귀는 직전 기록이 이탈일 때만 저장한다. 그래서 `away_events`는 학생·문제당 200행을 넘지 않는다.

같은 학생·문제의 요청이 겹쳐 와도 이 규칙이 깨지지 않도록, 저장할 때 `away_summaries` 행을 잠근다(`SELECT ... FOR UPDATE`). 이 행은 첫 기록 때 생기고, 그때만 `problems` 행을 잠가 둘이 생기는 것을 막는다.

조회(PROC-06)의 `awayCount`, `awayMs`, `openAwayCount`, `capped`는 저장하지 않고 `away_events`에서 계산한다. 이탈의 길이는 바로 다음 기록이 복귀일 때만 `awayMs`에 더하고, 그렇지 않은 이탈은 `openAwayCount`로 센다.

### testcase_generation_requests (S4)

모범답안으로 기대 출력을 만드는 비동기 요청. `id, professor_id FK, code, inputs jsonb, status, results jsonb, created_at`. 채점 큐를 거치므로 요청 후 조회한다(PROB-06). 문제와 연결되기 전 단계라 FK가 없다. 구조는 S4 착수 때 정한다 **(미정)**.

## 5. 결과 수신 멱등

큐는 at-least-once라 같은 결과가 두 번 올 수 있다(ADR 0001). 결과 종류마다 제약 하나로 막는다.

| 결과 | 멱등 수단 |
| --- | --- |
| JudgeResult | 제출 행을 잠그고(`SELECT … FOR UPDATE`) `status`를 본다. `DONE`은 `status`가 `DONE`이 아닐 때만, `FAILED`는 `PENDING`·`RUNNING`일 때만 반영한다(`contracts/README.md`의 멱등 규칙 표). 케이스 결과는 `UNIQUE (submission_id, testcase_id)`, 점수는 `scores.submission_id UNIQUE`로 중복 삽입 거부 |
| 채점 실패 | `judge_failures.submission_id UNIQUE` |
| LintResult | `lint_results.submission_id UNIQUE` |
| RunResult | 실행 행을 잠그고 `status`를 본다. 규칙은 JudgeResult와 같다. 케이스 결과는 `UNIQUE (run_id, case_no)` |

## 6. 주요 조회와 인덱스

| 기능 | 조회 | 인덱스 |
| --- | --- | --- |
| PROB-03 학생 문제 목록 | 문제마다 내 최신 제출의 판정·통과 수 | `submissions (problem_id, student_id, submitted_at DESC)` |
| RES-03 채점 검토 | 문제의 학생별 최신 제출과 점수 (미제출도 행으로) | 위 인덱스 + `enrollments (course_id)` + `scores.submission_id UNIQUE` |
| COURSE-02 수업 참여 | 참여 코드로 수업 찾기 | `courses.join_code UNIQUE` |
| ADMIN-01 `todayJudged`, `avgJudgeTimeMs` | 오늘 `judged_at` 건수, 최근 1시간 `judged_at - submitted_at` 평균 | `submissions (judged_at)` |
| ADMIN-02 실패 이력 | 최신순, 페이지 | `judge_failures (failed_at DESC)` |
| PROC-08 화면 이탈 기록 | 학생이 문제에 남긴 마지막 기록과 이탈 수 | `away_events (problem_id, student_id, id)` |
| PROC-06 화면 이탈 기록 조회 | 문제의 기록을 학생별·시간순으로 | 위 인덱스 |
| SUB-08 실행 간격 제한 | 학생의 마지막 실행 요청 | `runs (student_id, requested_at DESC)` |
| SUB-08 하루 지난 실행 기록 삭제 | `requested_at`이 기준 시각 전인 행 | `runs (requested_at)` |

큐 적재량과 워커(소비자) 수(ADMIN-01)는 DB가 아니라 RabbitMQ 관리 API에서 읽는다.

## 관련 문서

- 용어와 규칙: Notion 기획서 4·6절, 기능 명세서, API 명세서 V1
- 큐 메시지: `contracts/`, ADR 0001
- 스키마 적용 방식(Flyway 여부): ADR 0005, A와 논의 중
