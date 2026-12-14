# lint-worker

허용 요소 검사기. 제출 코드에서 쓰인 요소를 태그로 뽑아 문제의 정책과 대조하고, 범위 밖 요소가 있으면 FLAG와 근거(태그 · 줄 · 코드)를 돌려준다. FLAG는 판정이 아니고 점수에 반영하지 않는다. 학생 코드는 파싱만 하고 실행하지 않는다. 설계 배경은 기획서 7절, 메시지 계약은 `contracts/README.md`.

```bash
cd lint-worker
python -m venv .venv && source .venv/bin/activate         # Python 3.12. 윈도우는 .venv\Scripts\activate
pip install -r requirements.txt
python -m lint_worker                                     # lint.queue를 소비한다
python -m lint_worker check 파일.py --policy 정책.json     # 큐 없이 한 번 검사한다
```

Python은 채점 이미지와 같은 3.12를 쓴다. 버전이 다르면 받아들이는 문법과 노드 이름이 달라진다.

## 입력과 출력

`lint.queue`에서 `LintRequest`를 받아 `result.queue`로 `LintResult`를 보낸다. `check` 명령은 같은 검사를 큐 없이 돌려 `status` · `flagged` · `findings`만 출력한다. 정책 파일은 `LintRequest.policy`와 같은 모양이고, 없으면 금지 목록이 빈 `DENYLIST`다. 성공 지표의 샘플 측정에 쓴다.

```json
{ "mode": "DENYLIST", "banned": ["call:sorted", "call:sort", "import:heapq"] }
```

## 태그

| 태그 | 붙는 곳 | 예 |
| --- | --- | --- |
| `import:모듈` | `import a.b` → `import:a.b`, `from a import x` → `import:a` | `import:heapq` |
| `call:이름` | `f(...)` → `call:f`, `x.m(...)` → `call:m`. 마지막 이름만 본다 | `call:sorted` |
| `syntax:노드` | 구문 트리의 모든 노드. 이름은 Python 3.12 `ast`의 클래스 이름 | `syntax:ListComp`, `syntax:While`, `syntax:Pow` |
| `syntax:Recursion` | 함수가 자기 자신을 직접 부르는 호출. `f(...)` 안의 `f(...)`, 메서드 `f` 안의 `self.f(...)` · `클래스.f(...)` | |
| `syntax:TooDeep` | 중첩이 너무 깊어 검사하지 못한 코드. 정책과 상관없이 항상 `BANNED`로 낸다 | |

- **주석과 문자열**은 구문 트리에 없으므로 걸리지 않는다.
- **별칭:** `from m import a as b` 뒤의 `b(...)`는 `call:a`. `f = sorted`, `input = sys.stdin.readline` 같은 단순 대입은 한 단계만 되돌린다. 같은 이름에 여러 번 대입했으면 후보를 모두 낸다. 후보가 16개를 넘으면 호출마다 내지 않고 첫 호출 자리에 한 번만 낸다(태그 수가 후보 수 × 호출 수로 불어나지 않게).
- **학생이 정의한 이름**(`def`, `class`, 람다를 대입한 이름)을 그대로 부르는 호출은 태그가 없다. 메서드 호출(`x.sort()`)은 누구의 메서드인지 모르므로 항상 남는다.
- **범위:** 별칭과 정의는 그것이 보이는 범위(모듈 · 함수 · 클래스 본문) 안의 호출에만 적용한다. 함수 안의 지역 변수 `max = a`는 다른 함수의 `max(...)`를 가리지 않는다.
- **위치:** 줄은 1부터, 열은 0부터 세는 문자 위치. 메서드 호출은 메서드 이름이 적힌 자리, 연산자처럼 자기 위치가 없는 노드는 부모의 자리.
- **읽는 방식:** 채점 이미지는 코드를 `main.py`에 써서 `python main.py`로 실행한다. 검사기도 인터프리터가 파일을 읽는 절차를 그대로 따른다. BOM을 떼고, 첫 두 줄에서 `# coding:` 선언을 찾고, 선언이 있으면 그 줄까지는 바이트 그대로, 그 뒤는 선언한 코덱으로 읽는다. 다르게 읽으면 선언 한 줄로 검사기가 보는 코드와 실행되는 코드를 다르게 만들 수 있다.
- **태그가 되지 않는 것:** ASCII가 아닌 이름(한글 함수 이름 등. 계약의 태그 정규식이 받지 않는다), `Load` · `Store` 같은 문맥 노드.

## 대조

| 정책 | 근거가 생기는 조건 | `kind` |
| --- | --- | --- |
| 항상 | `call:eval`, `call:getattr` | `BANNED` |
| `DENYLIST`의 `banned` | 목록에 있는 태그가 나옴 | `BANNED` |
| `ALLOWLIST`의 `allowed` | 목록에도 기본 허용 집합에도 없는 태그가 나옴 | `NOT_ALLOWED` |
| `required` (두 방식 공통) | 목록의 태그가 한 번도 안 나옴 | `MISSING_REQUIRED` (줄 · 열 없음) |

- `import:` 태그만 하위 모듈까지 일치한다. `import:os`는 `import os.path`에 걸리고, 반대는 아니다.
- `required`에 적은 태그는 `ALLOWLIST`에서 허용으로 본다. `allowed`에 다시 적지 않아도 된다.
- 근거는 소스 순서로 100건까지 담는다. `MISSING_REQUIRED`는 그 뒤에 모두 붙는다. 근거의 `tag`와 `snippet`은 200자에서 자른다.
- 파싱할 수 없는 코드(문법 오류, 읽을 수 없는 인코딩 선언)는 `SKIPPED`이고 근거가 없다. 인터프리터도 실행하지 못하는 코드다.
- 문법은 맞는데 중첩이 너무 깊어(수천 겹) 구문 트리를 만들지 못한 코드는 `SKIPPED`가 아니라 `DONE`이고, 근거는 `BANNED` `syntax:TooDeep` 하나(줄 · 열 없음)다. 두 방식 모두에서 그렇다. 인터프리터의 한도가 검사기보다 몇 단계 깊어서 이런 코드는 실행될 수 있고, `SKIPPED`로 넘기면 깊게 중첩한 식 하나로 검사를 통째로 피할 수 있다. 이때 다른 근거(`MISSING_REQUIRED` 포함)는 내지 못한다.

**기본 허용 집합** (`check.py`의 `BASELINE`): `Module` `Expr` `Pass` `Assign` `AugAssign` `AnnAssign` `Name` `Constant` `JoinedStr` `FormattedValue` `Attribute` `Subscript` `Slice` `Tuple` `List` `Dict` `Set` `BinOp` `UnaryOp` `BoolOp` `Compare` `Call` `If` `FunctionDef` `Return` `Import` `ImportFrom`, 보조 노드(`arguments` `arg` `keyword` `alias` `comprehension` `withitem` `ExceptHandler` `match_case`, match 패턴), 연산자 전부. 반복문 · 컴프리헨션 · 람다 · 예외 처리 · 클래스 같은 학습 단위와 모든 `call:` · `import:` 태그는 들어 있지 않으므로 `ALLOWLIST`에서는 `call:print`도 적어야 한다.

## 못 잡는 것

- 인자나 컨테이너를 거친 호출: `map(sorted, xs)`, `fs[0](x)`, 두 단계 이상의 대입. `ALLOWLIST`에서는 `f = fs[0]; f(x)`가 모르는 이름 `call:f`로 걸리지만, 한글처럼 ASCII가 아닌 이름으로 받으면 태그가 없어 걸리지 않는다.
- 문자열로 실행하는 코드: `exec("...")`, `__import__("os")`. 항상 금지는 `eval` · `getattr`뿐이므로 필요하면 금지 목록에 넣는다.
- 실행 순서: 같은 범위 안에서는 순서를 따지지 않는다. 모듈 맨 위에서 내장 `sorted`를 쓴 뒤 같은 이름의 함수를 정의하면 앞의 호출도 학생 함수로 본다. `global` · `nonlocal`로 묶은 이름도 따라가지 못한다.
- 메서드의 타입: 학생이 만든 클래스의 `.sort()`도 `call:sort`다.
- `syntax:Recursion`이 붙지 않는 재귀: 상호 재귀(`a`가 `b`를, `b`가 `a`를 호출), 다른 객체를 거친 메서드 재귀(`self.left.insert(v)`, `self.next.length()`), 람다의 자기 호출. 타입을 모르면 `self.left.insert(v)`를 `self.items.insert(v)` 같은 위임 호출과 구분할 수 없다. 트리 · 연결 리스트를 클래스로 푼 제출은 재귀를 요구하면 `MISSING_REQUIRED`가 붙고, 금지하면 걸리지 않는다.
- 알고리즘. 금지한 함수를 직접 구현했는지는 보지 않는다.

그래서 FLAG는 교수의 코드 열람을 대신하지 않고, 위반 태그와 줄 번호는 학생에게 보여 주지 않는다.

## 메시지 처리

한 번에 한 건을 받고(prefetch 1), 결과 발행을 브로커가 확인한 뒤 ack한다.

| 상황 | 동작 |
| --- | --- |
| 읽을 수 없는 메시지(JSON이 아님, 필수 필드 없음, 타입이나 태그 모양이 다름, `code`가 65536자 초과) | `basic.reject(requeue=false)` → `lint.dlq` |
| 검사 중 예외, 결과 발행을 브로커가 거절 | `basic.reject(requeue=true)`. 재전달이 `delivery-limit` 3을 넘으면 `lint.dlq` |
| 브로커와 연결이 끊기거나 붙지 못함(TLS 검증 실패, 계정 오류, 큐 없음 포함) | 원인을 경고로 남기고 5초마다 다시 붙는다. 처리 중이던 메시지는 브로커가 다시 준다 |
| 계정 환경 변수가 없거나 CA 파일을 읽을 수 없음 | 재시도하지 않고 바로 끝난다 |
| SIGTERM | 바로 끝낸다 |

같은 요청이 두 번 처리될 수 있다. 받는 쪽이 `lint_results.submission_id UNIQUE`로 거른다. 로그에는 제출 번호 · 상태 · 근거 수만 남기고 코드는 남기지 않는다.

검사하는 동안에는 브로커에 heartbeat를 보내지 못하므로 한 건이 오래 걸리면 안 된다. 65536자 제출은 1~2초 안에 끝난다. 알려진 가장 느린 입력은 점으로 수만 번 이은 `import a.a.a…`로, CPython 파서가 느려 10초쯤 걸린다. 파서를 괴롭히는 다른 모양 100여 가지는 모두 1초 안에 끝났다.

## 환경 변수

| 이름 | 기본값 | 뜻 |
| --- | --- | --- |
| `RABBITMQ_HOST` | `localhost` | 브로커 주소 |
| `RABBITMQ_PORT` | `5672` | 운영은 AMQPS `5671` |
| `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD` | 없음(필수) | 루트 `.env`와 같은 이름 |
| `RABBITMQ_CA_FILE` | 없음 | 주면 TLS로 붙고 이 CA로 서버 인증서를 검증한다 |

## 테스트

```bash
pip install -r requirements.txt jsonschema
python -m unittest discover -s tests -v
```

브로커 없이 돈다. `jsonschema`는 결과가 `contracts/lint-result.schema.json`에 맞는지 볼 때만 쓴다.
