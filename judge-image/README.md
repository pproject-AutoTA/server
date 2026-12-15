# judge-image

학생 코드를 실행하는 채점 컨테이너 이미지. judge-worker가 제출 1건마다 컨테이너 하나를 띄우고, 테스트케이스는 그 안에서 모두 실행한다. 측정·판정 기준은 `docs/adr/0004-cpu-time-limit.md`와 `contracts/README.md`의 판정 규칙을 따른다.

```bash
docker build -t autota/judge-image:local judge-image
```

## 입력

표준 입력으로 `JudgeRequest` JSON을 그대로 넣는다(`contracts/judge-request.schema.json`). 읽는 필드는 `code`, `judgeMode`, `publicTestCode`, `hiddenTestCode`, `cpuTimeLimitMs`, `memoryLimitMb`, `testcases`이고 나머지는 무시한다. `judgeMode`가 없으면 `STDIO`다. 표준 입력은 EOF까지 읽으므로 보낸 뒤 닫아야 한다.

bind mount나 파일 복사를 쓰지 않는 이유: judge-worker가 컨테이너 안에서 호스트 Docker를 쓰면 mount 경로가 호스트 기준이라 꼬이고, K8s에서도 Pod에 붙여 넣는 한 가지 방식으로 같아진다.

## 출력

케이스가 끝날 때마다 표준 출력에 한 줄씩 쓴다. `no` 오름차순이고, 한 줄의 모양은 `RunResult.cases`의 원소와 같다(`JudgeResult.cases`의 원소에 `stderr`를 더한 것).

```json
{"no": 1, "verdict": "AC", "cpuTimeMs": 20, "memoryKb": 11480, "actualOutput": "YES\n", "stderr": ""}
```

`judgeMode`가 `PYTEST`면 케이스 줄이 모두 나온 뒤 한 줄을 더 쓴다. 뜻은 아래 "pytest 채점"에 있다.

```json
{"tamperSuspected": false}
```

| 종료 코드 | 뜻 | judge-worker가 할 일 |
| --- | --- | --- |
| 0 | 전 케이스 실행 완료. 줄 수 = 케이스 수(`PYTEST`면 + 1) | 제출 verdict를 집계해 `DONE` 발행 |
| 2 | 요청 형식 오류. 표준 에러에 사유 | 재시도해도 같으므로 채점 실패 처리 |
| 3 | 스크립트 내부 오류. 표준 에러에 traceback | 채점 실패(재시도) |
| 그 외 (137 등) | 컨테이너가 도중에 죽음 | 받은 줄까지는 그대로 쓰고, 다음 케이스는 종료 원인대로(OOMKilled → `MLE`, 그 외 → `RE`), 나머지는 `SKIPPED` |

학생 코드의 표준 에러는 케이스 결과의 `stderr`에 싣는다. 컨테이너의 표준 에러에는 스크립트 자신의 오류만 나온다. judge-worker는 `stderr`를 코드 실행(SUB-08) 결과에만 싣고 제출 채점 결과에서는 뺀다. 비공개 케이스의 입력이 에러 메시지로 새지 않게 하려는 것이다.

## 판정

케이스마다 위에서부터 먼저 맞는 것으로 정한다.

| 순서 | verdict | 조건 |
| --- | --- | --- |
| 1 | `RE` | 표준 출력이 1MB를 넘음(넘는 즉시 끊는다) |
| 2 | `TLE` | CPU 시간이 제한을 넘음, 또는 벽시계 상한(제한 × 3 + 2초)을 넘음 |
| 3 | `MLE` | `MemoryError`로 비정상 종료, 컨테이너 메모리 증가분이 제한 + 16MB를 넘음, 최대 RSS가 제한을 넘음, 또는 커널 OOM kill 발생 |
| 4 | `RE` | 종료 코드가 0이 아님(예외, 문법 오류, 시그널) |
| 5 | `AC` / `WA` | 줄 끝 공백과 마지막 개행을 무시하고 기대 출력과 바이트로 비교. 떼는 공백은 ASCII 공백(스페이스, 탭, CR 등)뿐이다 |

- **CPU 시간**: 실행 전후 컨테이너 cgroup `cpu.stat`(`usage_usec`)의 차이에서 `run.py` 자신이 쓴 몫(출력 읽기, 감시)을 뺀 값. 학생 코드가 띄운 프로세스가 모두 합산된다. 10ms마다 확인해 넘으면 끊으므로 TLE의 `cpuTimeMs`는 제한보다 조금 크게 나온다.
- **메모리**: 두 겹으로 건다. 케이스 프로세스에 `RLIMIT_AS`를 제한값으로 걸고(가상 주소 공간 기준이라 RSS가 제한에 닿기 전에 `MemoryError`가 난다), 컨테이너 cgroup의 메모리 사용량(`memory.current` − 파일 캐시)도 10ms마다 본다. memfd·tmpfs 파일·공유 메모리·여러 프로세스로 나눠 쓴 메모리는 `RLIMIT_AS`와 RSS에 잡히지 않고 뒤쪽에만 잡힌다. `memoryKb`는 `wait4`의 `ru_maxrss`이고, 바닥값은 `run.py`의 RSS(약 11~14MB)다.
- **MLE·TLE 표시의 한계**: 실패한 제출이 표준 에러 마지막 줄을 `MemoryError`로 꾸미면 RE 대신 MLE로 나온다. 실패 종류의 표시만 바뀌고 AC가 되지는 않는다.
- **`actualOutput`**: 표준 출력 앞 1KB(바이트 기준, 글자 중간에서 자르지 않는다). NUL 문자는 U+FFFD로 바꾼다.
- **`stderr`**: 표준 에러 마지막 4KB(바이트 기준). Python traceback은 끝에 있으므로 뒤를 남긴다. 학생 코드는 `/work/main.py`로 실행하므로 traceback의 `line N`이 제출한 코드의 줄 번호다. 시간·메모리 초과로 끊긴 케이스는 traceback이 없을 수 있다.

## pytest 채점

케이스마다 `/work`에 제출 코드(`solution.py`)와 그 케이스가 속한 테스트 파일(`test_public.py` 또는 `test_hidden.py`)만 두고 `pytest_case.py`로 테스트 함수 하나를 실행한다. 격리·측정·정리는 위와 같은 코드가 한다. pytest와 의존 패키지는 `requirements.txt`에 버전을 고정해 이미지에 넣는다.

위 판정표의 시간(2번)과 메모리(3번)는 그대로이고 그다음은 `pytest_case.py`의 종료 코드로 정한다.

| 종료 코드 | verdict | 조건 |
| --- | --- | --- |
| 10 | `AC` | 테스트 통과. 0으로 하면 학생 코드의 `os._exit(0)`이 통과로 보인다 |
| 11 | `WA` | 단언 실패(`assert`, `pytest.fail`, `pytest.raises` 불일치) |
| 그 밖 | `RE` | 다른 예외, import·문법 오류, 도중에 프로세스가 끝남, 일부라도 건너뜀(skip·xfail) |

- **`actualOutput`**: 실패 메시지 앞 1KB. 통과하면 빈 문자열이다. 학생 코드와 테스트가 출력한 글자는 `stderr`로 가고, 마지막 4KB만 남으므로 출력 1MB 상한(1번)에는 걸리지 않는다.
- **`tamperSuspected`**: 통과한 첫 케이스를 한 번 더 실행하면서 테스트가 끝난 뒤 반드시 실패시킨다. 그래도 10으로 끝나면 `true`다. 통과한 케이스가 없으면 실행하지 않고 `false`다.
- **한계**: 테스트와 학생 코드가 한 프로세스라 조작을 다 잡지는 못한다. 예를 들어 `__eq__`가 항상 참인 객체를 돌려주면 `AC`이고 `tamperSuspected`도 `false`다. 비공개 케이스를 도는 동안에는 학생 코드가 그 테스트 파일을 읽을 수 있고, 예외 메시지에 실어 보내면 `actualOutput`(1KB)에 남는다. core-api는 마감 뒤에 비공개 케이스의 `actualOutput`을 학생에게 보여 준다. 막으려면 학생 코드를 다른 프로세스에서 돌려야 한다(SUB-07).
- **비용**: 테스트마다 pytest가 새로 떠서 빈 테스트도 CPU 시간 약 0.5초, RSS 약 36MB가 든다(로컬 Docker에서 잰 값).

## 띄울 때 걸어야 하는 옵션

격리는 이미지가 아니라 띄우는 쪽이 건다. `tests/test_image.py`의 `run_flags`가 기준이다.

```bash
docker run --rm -i \
  --network none --ipc none \
  --read-only \
  --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,uid=10001,gid=10001,mode=700 \
  --user 10001:10001 \
  --cap-drop ALL --security-opt no-new-privileges \
  --pids-limit 64 \
  --memory 320m --memory-swap 320m \
  autota/judge-image:local < request.json
```

- **`/work`**: 학생 코드의 작업 디렉터리. 케이스가 끝날 때마다 안을 모두 비운다. tmpfs라 여기 쓴 파일도 메모리 사용량에 들어간다.
- **`--ipc none`**: `/dev/shm`을 없앤다. K8s Pod에는 `/dev/shm`이 항상 있어서, `run.py`가 케이스마다 `/dev/shm`·`/dev/mqueue`·System V IPC도 비운다. 앞 케이스의 계산 결과를 뒤 케이스로 넘기지 못하게 하는 것이다.
- **`--memory`**: 문제의 `memoryLimitMb` + 256MB. 요청을 파싱하는 몫과, 메모리 감시가 10ms 간격이라 생기는 틈을 받아 준다. 케이스 제한은 위의 두 겹이 먼저 걸고 이쪽은 안전장치다. 그래도 넘으면 컨테이너가 OOMKilled(137)로 죽고 judge-worker가 위 표대로 처리한다.
- **`--pids-limit`**: 프로세스 수 제한은 이것으로 한다. `RLIMIT_NPROC`는 쓰지 않는다. 같은 UID의 프로세스를 컨테이너 구분 없이 세기 때문에, 한 제출의 fork 폭탄이 같은 노드의 다른 채점까지 막는다.
- **`--init`을 쓰지 않는다.** `run.py`가 PID 1이어야 한다. 케이스가 끝날 때 `kill(-1)`로 남은 프로세스를 모두 정리하고, PID 1이라 학생 코드의 시그널을 받지 않는다. K8s에서는 `shareProcessNamespace`를 켜지 않는다.
- cgroup v2가 필요하다(ADR 0004).

## 테스트

이미지를 실제로 띄워 판정과 격리를 확인한다. Docker와 Python 3만 있으면 된다.

```bash
python -m unittest discover -s judge-image/tests -v
```

호스트에 Python이 없으면 Docker 안에서 돌린다.

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:/repo:ro" docker:cli \
  sh -c "apk add -q python3 && cd /repo && python3 -B -m unittest discover -s judge-image/tests -v"
```

| 묶음 | 확인하는 것 |
| --- | --- |
| `VerdictTest` | AC·WA·TLE·MLE·RE, 출력 비교 규칙, 측정값, 요청 형식 오류 |
| `PytestTest` | pytest 채점의 판정, 실패 메시지, 변조 의심, 공개·비공개 파일 분리 |
| `AttackTest` | 공격 5종(네트워크 접속, 파일 쓰기, 프로세스 폭증, 메모리 폭주, 무한 출력)이 막히고 다음 케이스가 정상 채점되는지 |
| `TamperTest` | 케이스 사이에 파일·프로세스·IPC가 남지 않는지, 학생 코드가 `run.py` 프로세스를 읽거나 죽이지 못하는지, RSS에 안 잡히는 메모리도 제한에 걸리는지 |
