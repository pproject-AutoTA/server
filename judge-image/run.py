"""채점 컨테이너의 실행 스크립트.

표준 입력으로 JudgeRequest JSON(contracts/judge-request.schema.json)을 받아
테스트케이스를 no 순서로 모두 실행하고, 케이스가 끝날 때마다 결과 한 줄(JSON)을
표준 출력에 쓴다. 한 줄의 모양은 RunResult.cases의 원소와 같다(JudgeResult.cases에 stderr를 더한 것).
judgeMode가 PYTEST면 마지막에 {"tamperSuspected": ...} 한 줄을 더 쓴다.

종료 코드: 0 전 케이스 실행 완료, 2 요청 형식 오류, 3 스크립트 내부 오류.
측정·판정 기준은 docs/adr/0004-cpu-time-limit.md, contracts/README.md.
"""

import ctypes
import itertools
import json
import math
import os
import resource
import signal
import struct
import subprocess
import sys
import threading
import time
import traceback

WORK_ROOT = "/work"
# 학생 코드가 쓸 수 있는 곳. 케이스가 끝날 때마다 비운다. 뒤의 둘은 K8s Pod에 항상 있다.
WRITABLE_DIRS = (WORK_ROOT, "/dev/shm", "/dev/mqueue")
OUTPUT_LIMIT = 1 << 20  # 표준 출력이 이보다 길면 끊고 RE
ACTUAL_OUTPUT_BYTES = 1024  # 결과에 싣는 출력 길이
STDERR_TAIL_BYTES = 4096
FILE_SIZE_LIMIT = 16 << 20
OPEN_FILES_LIMIT = 64
POLL_SEC = 0.01
CHUNK = 65536
# CPU 시간이 쌓이지 않는 대기 코드를 끊는 벽시계 상한: 제한 × WALL_FACTOR + WALL_EXTRA_SEC
WALL_FACTOR = 3
WALL_EXTRA_SEC = 2.0
# 컨테이너 전체 메모리 증가분이 제한 + 이 값을 넘으면 끊는다. 파이프 버퍼·페이지 테이블 몫이다.
MEMORY_MARGIN = 16 << 20
MAX_CPU_LIMIT_MS = 3_600_000
MAX_MEMORY_LIMIT_MB = 1 << 20

CGROUP = "/sys/fs/cgroup"

PYTEST_CASE = "/opt/judge/pytest_case.py"
# pytest_case.py의 종료 코드. 그 밖의 값은 모두 RE다.
PYTEST_PASSED = 10
PYTEST_FAILED = 11

EXIT_BAD_REQUEST = 2
EXIT_INTERNAL = 3

PR_SET_DUMPABLE = 4
IPC_RMID = 0
FRAME = struct.Struct(">Q")
LIBC = ctypes.CDLL(None, use_errno=True)


class BadRequest(Exception):
    pass


def harden():
    """학생 프로세스가 이 프로세스를 들여다보거나 멈추지 못하게 한다.

    학생 코드는 같은 UID로 돈다. dumpable을 끄면 /proc/1/mem·fd·environ을 읽지 못해
    기대 출력을 훔치거나 결과 출력(fd 1)에 직접 쓰지 못한다.
    """
    if LIBC.prctl(PR_SET_DUMPABLE, 0, 0, 0, 0) != 0:
        raise OSError(ctypes.get_errno(), "prctl(PR_SET_DUMPABLE) 실패")
    if os.getpid() == 1:
        # PID 1은 핸들러가 없는 시그널을 받지 않는다. Python 기본 SIGINT 핸들러를 걷어
        # 학생 코드가 kill(1, SIGINT)로 채점을 실패시키지 못하게 한다.
        signal.signal(signal.SIGINT, signal.SIG_DFL)


# --- 요청 적재 -------------------------------------------------------------
# 자식의 ru_maxrss는 fork 시점 부모의 RSS를 물려받는다(exec 때 이전 mm의 최고치가 넘어온다).
# 이 프로세스가 테스트케이스를 메모리에 올리면 입력이 큰 문제에서 memoryKb가 부풀어 MLE로 오판한다.
# 그래서 요청 파싱은 먼저 갈라 둔 프로세스가 하고 케이스별로 잘라 memfd에 담는다.
# 이 프로세스는 입력과 기대 출력을 memfd에서 조각 단위로만 읽는다.


def write_all(fd, data):
    view = memoryview(data)
    while view:
        view = view[os.write(fd, view):]


def write_frame(fd, data):
    write_all(fd, FRAME.pack(len(data)))
    write_all(fd, data)


def limit(request, key, maximum):
    value = request.get(key)
    if type(value) is not int or not 0 < value <= maximum:
        raise BadRequest(f"{key}는 1 이상 {maximum} 이하의 정수여야 한다")
    return value


def pytest_files(request, testcases):
    """공개·비공개 테스트 코드. 케이스마다 함수 이름과 그 함수가 든 파일이 있어야 한다."""
    files = {True: request.get("publicTestCode"), False: request.get("hiddenTestCode")}
    if not all(code is None or isinstance(code, str) for code in files.values()):
        raise BadRequest("publicTestCode와 hiddenTestCode는 문자열이거나 null이어야 한다")
    for case in testcases:
        name, is_public = case.get("name"), case.get("isPublic")
        if not isinstance(name, str) or not name.isidentifier():
            raise BadRequest("PYTEST의 testcases 원소는 name(함수 이름)을 가져야 한다")
        if type(is_public) is not bool or files[is_public] is None:
            raise BadRequest("PYTEST의 testcases 원소는 isPublic과 그쪽 테스트 코드를 가져야 한다")
    return files[True] or "", files[False] or ""


def load_request(fd):
    try:
        request = json.loads(sys.stdin.buffer.read())
    except (ValueError, RecursionError) as e:
        raise BadRequest(f"JSON 파싱 실패: {e}") from None
    if not isinstance(request, dict):
        raise BadRequest("요청이 JSON 객체가 아니다")
    code = request.get("code")
    if not isinstance(code, str):
        raise BadRequest("code는 문자열이어야 한다")
    testcases = request.get("testcases")
    if not isinstance(testcases, list) or not testcases:
        raise BadRequest("testcases는 비어 있지 않은 배열이어야 한다")
    for case in testcases:
        if (
            not isinstance(case, dict)
            or type(case.get("no")) is not int
            or not isinstance(case.get("input"), str)
            or not isinstance(case.get("expectedOutput"), str)
        ):
            raise BadRequest("testcases 원소는 no(정수), input, expectedOutput(문자열)을 가져야 한다")
    mode = request.get("judgeMode") or "STDIO"
    if mode not in ("STDIO", "PYTEST"):
        raise BadRequest("judgeMode는 STDIO 또는 PYTEST여야 한다")
    is_pytest = mode == "PYTEST"
    test_files = pytest_files(request, testcases) if is_pytest else ()
    header = {
        "pytest": is_pytest,
        "cpuTimeLimitMs": limit(request, "cpuTimeLimitMs", MAX_CPU_LIMIT_MS),
        "memoryLimitMb": limit(request, "memoryLimitMb", MAX_MEMORY_LIMIT_MB),
        "count": len(testcases),
    }
    # 짝 없는 서로게이트도 바이트로 그대로 옮긴다. 다른 글자로 바꾸면 비교가 틀어진다.
    write_frame(fd, json.dumps(header).encode())
    for source in (code, *test_files):
        write_frame(fd, source.encode("utf-8", "surrogatepass"))
    for case in sorted(testcases, key=lambda c: c["no"]):
        write_frame(fd, str(case["no"]).encode())
        if is_pytest:
            write_frame(fd, case["name"].encode())
            write_frame(fd, b"public" if case["isPublic"] else b"hidden")
            continue
        write_frame(fd, case["input"].encode("utf-8", "surrogatepass"))
        write_frame(fd, case["expectedOutput"].encode("utf-8", "surrogatepass"))


def load_request_in_child(fd):
    pid = os.fork()
    if pid == 0:
        try:
            load_request(fd)
            os._exit(0)
        except BadRequest as e:
            print(f"요청 형식 오류: {e}", file=sys.stderr, flush=True)
            os._exit(EXIT_BAD_REQUEST)
        except BaseException:
            traceback.print_exc()
            os._exit(EXIT_INTERNAL)
    _, status = os.waitpid(pid, 0)
    exit_code = os.waitstatus_to_exitcode(status)
    if exit_code != 0:
        sys.exit(exit_code if exit_code > 0 else EXIT_INTERNAL)


class Frames:
    """memfd에 담긴 프레임을 차례로 가리킨다. 내용은 요청할 때만 읽는다."""

    def __init__(self, fd):
        self.fd = fd
        self.pos = 0

    def next(self):
        """다음 프레임의 (위치, 길이)."""
        (size,) = FRAME.unpack(self.read(self.pos, FRAME.size))
        span = (self.pos + FRAME.size, size)
        self.pos += FRAME.size + size
        return span

    def read(self, offset, size):
        return b"".join(self.chunks(offset, size))

    def chunks(self, offset, size):
        end = offset + size
        while offset < end:
            chunk = os.pread(self.fd, min(CHUNK, end - offset), offset)
            if not chunk:
                raise EOFError("요청 버퍼가 중간에 끝났다")
            offset += len(chunk)
            yield chunk


# --- 측정 ------------------------------------------------------------------


def cgroup_values(name, *keys):
    """cgroup 파일의 `키 값` 줄에서 keys의 값을 찾는다. 파일이 없으면(cgroup v1 등) None."""
    try:
        with open(f"{CGROUP}/{name}") as f:
            found = dict(line.split(" ", 1) for line in f if " " in line)
        return [int(found[key]) for key in keys]
    except (OSError, KeyError, ValueError):
        return None


def cpu_usage_usec():
    values = cgroup_values("cpu.stat", "usage_usec")
    return values[0] if values else None


def own_cpu_usec():
    return time.process_time_ns() // 1000


def charged_memory():
    """컨테이너가 붙들고 있는 메모리(바이트). 다시 읽어 올 수 있는 파일 캐시는 뺀다.

    프로세스 RSS에 잡히지 않는 memfd·tmpfs·공유 메모리·커널 객체도 여기에는 잡힌다.
    """
    try:
        with open(f"{CGROUP}/memory.current") as f:
            current = int(f.read())
    except (OSError, ValueError):
        return None
    cache = cgroup_values("memory.stat", "active_file", "inactive_file")
    return current - sum(cache) if cache else current


def oom_kill_count():
    values = cgroup_values("memory.events", "oom_kill")
    return values[0] if values else 0


# --- 케이스 실행 -----------------------------------------------------------


class Drain(threading.Thread):
    """파이프를 끝까지 읽는다. 앞(또는 뒤) keep 바이트만 남기고 나머지는 버린다.

    읽기를 멈추면 학생 프로세스가 write에서 막히므로 상한을 넘어도 계속 읽는다.
    """

    def __init__(self, fd, keep, tail=False):
        super().__init__(daemon=True)
        self.fd = fd
        self.keep = keep
        self.tail = tail
        self.total = 0
        self.data = bytearray()

    def run(self):
        while True:
            chunk = os.read(self.fd, CHUNK)
            if not chunk:
                return
            self.total += len(chunk)
            if self.tail:
                self.data = (self.data + chunk)[-self.keep:]
            elif len(self.data) < self.keep:
                self.data += chunk[: self.keep - len(self.data)]


def kill_all(pid):
    """학생 코드가 띄운 프로세스를 모두 죽인다.

    컨테이너 안에서는 이 스크립트가 PID 1이라 kill(-1)이 자신을 뺀 전부에 닿는다.
    setsid로 빠져나간 프로세스도 남지 않는다. 컨테이너 밖에서 돌릴 때는 프로세스 그룹만 죽인다.
    """
    try:
        if os.getpid() == 1:
            os.kill(-1, signal.SIGKILL)
        elif pid:
            os.killpg(pid, signal.SIGKILL)
    except ProcessLookupError:
        pass


def reap_orphans():
    if os.getpid() != 1:
        return
    while True:
        try:
            os.waitpid(-1, 0)
        except ChildProcessError:
            return


def clear_dir(root):
    """root 아래를 모두 지운다.

    재귀도 경로 문자열도 쓰지 않는다. 수천 단계로 중첩된 디렉터리나 권한을 0으로 바꾼
    디렉터리를 만들어 정리를 실패시키는 시도가 통하지 않는다. 지운 항목은 다시 훑지 않아
    파일이 많아도 개수에 비례하는 시간만 든다.
    """
    open_dir = os.O_RDONLY | os.O_DIRECTORY | os.O_CLOEXEC
    try:
        os.chmod(root, 0o700)  # 학생 코드가 권한을 바꿔 뒀을 수 있다
    except OSError:
        pass  # 소유자가 아니면(K8s emptyDir 등) 학생 코드도 못 바꾼다
    current = os.open(root, open_dir)
    depth = 0
    try:
        while True:
            descend = None
            with os.scandir(current) as entries:
                for entry in entries:
                    if not entry.is_dir(follow_symlinks=False):
                        os.unlink(entry.name, dir_fd=current)
                        continue
                    try:
                        os.rmdir(entry.name, dir_fd=current)
                    except OSError:
                        descend = entry.name  # 비어 있지 않다. 들어가서 비운 뒤 돌아와 지운다
                        break
            if descend is not None:
                os.chmod(descend, 0o700, dir_fd=current)
                child = os.open(descend, open_dir | os.O_NOFOLLOW, dir_fd=current)
                os.close(current)
                current = child
                depth += 1
            elif depth == 0:
                return
            else:
                parent = os.open("..", open_dir, dir_fd=current)
                os.close(current)
                current = parent
                depth -= 1
    finally:
        os.close(current)


def remove_sysv_ipc():
    """System V 공유 메모리·메시지 큐·세마포어를 지운다. 만든 프로세스가 죽어도 남는 것들이다."""
    for kind in ("shm", "msg", "sem"):
        try:
            with open(f"/proc/sysvipc/{kind}") as f:
                ids = [int(line.split()[1]) for line in f.readlines()[1:]]
        except (OSError, ValueError, IndexError):
            continue
        for ipc_id in ids:
            if kind == "shm":
                LIBC.shmctl(ipc_id, IPC_RMID, None)
            elif kind == "msg":
                LIBC.msgctl(ipc_id, IPC_RMID, None)
            else:
                LIBC.semctl(ipc_id, 0, IPC_RMID)


def clean_up(pid):
    """케이스가 남긴 프로세스·파일·IPC를 없앤다. 다음 케이스는 빈 상태에서 시작한다."""
    kill_all(pid)
    reap_orphans()
    for path in WRITABLE_DIRS:
        # 작업 디렉터리는 학생 코드가 권한을 0으로 바꿔 뒀어도 비운다(clear_dir이 되돌린다).
        if path == WORK_ROOT or (os.path.isdir(path) and os.access(path, os.W_OK)):
            clear_dir(path)
    remove_sysv_ipc()
    LIBC.malloc_trim(0)  # 이 프로세스의 RSS가 다음 케이스의 memoryKb 바닥값이 된다


def run_case(files, argv, input_chunks, cpu_limit_ms, memory_limit_mb):
    """작업 디렉터리에 files를 두고 `python argv`를 한 번 실행해 측정값을 돌려준다. 판정은 하지 않는다."""
    memory_bytes = memory_limit_mb << 20
    # RLIMIT_CPU는 초 단위라 판정에 못 쓴다. 올림 + 1초로 걸어 안전장치로만 둔다(ADR 0004).
    cpu_seconds = math.ceil(cpu_limit_ms / 1000) + 1

    def set_limits():
        resource.setrlimit(resource.RLIMIT_AS, (memory_bytes, memory_bytes))
        resource.setrlimit(resource.RLIMIT_CPU, (cpu_seconds, cpu_seconds))
        resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
        resource.setrlimit(resource.RLIMIT_FSIZE, (FILE_SIZE_LIMIT, FILE_SIZE_LIMIT))
        resource.setrlimit(resource.RLIMIT_NOFILE, (OPEN_FILES_LIMIT, OPEN_FILES_LIMIT))
        try:
            # 컨테이너 메모리가 바닥나면 이 스크립트보다 학생 프로세스가 먼저 죽게 한다.
            with open("/proc/self/oom_score_adj", "w") as f:
                f.write("1000")
        except OSError:
            pass

    env = {
        "PATH": "/usr/local/bin:/usr/bin:/bin",
        "HOME": WORK_ROOT,
        "LANG": "C.UTF-8",
        "PYTHONUTF8": "1",
        "PYTHONDONTWRITEBYTECODE": "1",
        "PYTHONHASHSEED": "0",  # 재채점해도 set·dict 순서가 같게
    }
    stdin_fd = os.memfd_create("stdin")
    out_read, out_write = os.pipe()
    err_read, err_write = os.pipe()
    write_ends = [out_write, err_write]
    # 읽는 스레드를 학생 프로세스보다 먼저 띄운다. fork 폭탄이 pids 한도를 채운 뒤에는 못 띄운다.
    stdout = Drain(out_read, OUTPUT_LIMIT)
    stderr = Drain(err_read, STDERR_TAIL_BYTES, tail=True)
    pid = 0
    try:
        stdout.start()
        stderr.start()
        for name, content in files.items():
            with open(os.path.join(WORK_ROOT, name), "wb") as f:
                f.write(content)
        for chunk in input_chunks:
            write_all(stdin_fd, chunk)
        os.lseek(stdin_fd, 0, os.SEEK_SET)

        oom_before = oom_kill_count()
        memory_before = charged_memory()
        cpu_before = cpu_usage_usec()
        own_before = own_cpu_usec()
        started = time.monotonic()
        proc = subprocess.Popen(
            [sys.executable, *argv],
            stdin=stdin_fd,
            stdout=out_write,
            stderr=err_write,
            cwd=WORK_ROOT,
            env=env,
            close_fds=True,
            start_new_session=True,
            preexec_fn=set_limits,
        )
        pid = proc.pid
        while write_ends:
            os.close(write_ends.pop())

        def cpu_used_usec():
            # cgroup 전체에서 이 스크립트가 쓴 몫(출력 읽기, 감시)을 뺀다.
            return (cpu_usage_usec() - cpu_before) - (own_cpu_usec() - own_before)

        cpu_limit_usec = cpu_limit_ms * 1000
        wall_limit = cpu_limit_ms / 1000 * WALL_FACTOR + WALL_EXTRA_SEC
        memory_ceiling = None if memory_before is None else memory_before + memory_bytes + MEMORY_MARGIN
        killed_for = None
        while True:
            waited, status, usage = os.wait4(pid, os.WNOHANG)
            if waited:
                break
            if killed_for is None:
                if stdout.total > OUTPUT_LIMIT:
                    killed_for = "OUTPUT"
                elif cpu_before is not None and cpu_used_usec() > cpu_limit_usec:
                    killed_for = "CPU"
                elif memory_ceiling is not None and charged_memory() > memory_ceiling:
                    killed_for = "MEMORY"
                elif time.monotonic() - started > wall_limit:
                    killed_for = "WALL"
                if killed_for:
                    kill_all(pid)
            time.sleep(POLL_SEC)
        proc.returncode = os.waitstatus_to_exitcode(status)
        if cpu_before is not None:
            cpu_ms = max(0, cpu_used_usec()) // 1000
        else:
            # cgroup v2가 아닌 환경. 주 프로세스와 기다린 자손의 rusage로 대신한다.
            cpu_ms = int((usage.ru_utime + usage.ru_stime) * 1000)

        # 남은 자손이 파이프를 쥐고 있으면 읽는 스레드가 끝나지 않는다. 먼저 죽인다.
        kill_all(pid)
        stdout.join()
        stderr.join()
        return {
            "exit_code": proc.returncode,
            "killed_for": killed_for,
            "cpu_ms": cpu_ms,
            "memory_kb": usage.ru_maxrss,
            "oom_killed": oom_kill_count() > oom_before,
            "stdout": bytes(stdout.data),
            "stdout_total": stdout.total,
            "stderr_tail": bytes(stderr.data),
        }
    finally:
        for fd in write_ends:
            os.close(fd)
        clean_up(pid)
        for drain in (stdout, stderr):
            if drain.ident is not None:
                drain.join()
        os.close(out_read)
        os.close(err_read)
        os.close(stdin_fd)


# --- 판정 ------------------------------------------------------------------


def normalized_lines(chunks):
    """줄 단위로 끊어 줄 끝 공백을 뗀다. 한꺼번에 올리지 않고 조각을 받아 흘려보낸다."""
    rest = b""
    for chunk in chunks:
        *lines, rest = (rest + chunk).split(b"\n")
        for line in lines:
            yield line.rstrip()
    yield rest.rstrip()


def same_output(actual_chunks, expected_chunks):
    """줄 끝 공백과 마지막 개행을 무시하고 비교한다(기획서 6절).

    모자란 쪽을 빈 줄로 채워 비교하므로 끝에 붙은 빈 줄은 있으나 없으나 같다.
    바이트로 비교한다. 공백은 ASCII 공백만 뗀다.
    """
    pairs = itertools.zip_longest(
        normalized_lines(actual_chunks), normalized_lines(expected_chunks), fillvalue=b""
    )
    return all(actual == expected for actual, expected in pairs)


def died_of_memory_error(stderr_tail):
    """잡히지 않은 MemoryError로 끝났는가. traceback의 마지막 줄만 본다.

    stderr 전체에서 찾으면 traceback에 찍힌 소스 줄(`except MemoryError:` 등) 때문에 RE를 MLE로 오판한다.
    """
    lines = stderr_tail.rstrip().rsplit(b"\n", 1)
    return lines[-1].startswith(b"MemoryError")


def limit_verdict(run, cpu_limit_ms, memory_limit_mb, ok_code=0):
    """출력·시간·메모리 상한에 걸렸으면 그 판정, 아니면 None."""
    failed = run["exit_code"] != ok_code
    if run["killed_for"] == "OUTPUT" or run["stdout_total"] > OUTPUT_LIMIT:
        return "RE"
    if run["killed_for"] in ("CPU", "WALL") or run["cpu_ms"] > cpu_limit_ms:
        return "TLE"
    # RLIMIT_AS에 걸리면 Python은 MemoryError로 죽는다. 종료 코드는 다른 예외와 같아 stderr로 구분한다.
    if (
        run["killed_for"] == "MEMORY"
        or run["oom_killed"]
        or run["memory_kb"] > memory_limit_mb * 1024
        or (failed and died_of_memory_error(run["stderr_tail"]))
    ):
        return "MLE"
    return None


def judge(run, expected_chunks, cpu_limit_ms, memory_limit_mb):
    verdict = limit_verdict(run, cpu_limit_ms, memory_limit_mb)
    if verdict:
        return verdict
    if run["exit_code"] != 0:
        return "RE"
    return "AC" if same_output([run["stdout"]], expected_chunks) else "WA"


def judge_pytest(run, cpu_limit_ms, memory_limit_mb):
    verdict = limit_verdict(run, cpu_limit_ms, memory_limit_mb, ok_code=PYTEST_PASSED)
    if verdict:
        return verdict
    return {PYTEST_PASSED: "AC", PYTEST_FAILED: "WA"}.get(run["exit_code"], "RE")


def actual_output(stdout):
    # NUL은 PostgreSQL text에 못 들어가므로 바꿔 둔다. 1KB는 바이트 기준으로 자른다.
    text = stdout[: ACTUAL_OUTPUT_BYTES * 2].decode("utf-8", "replace").replace("\x00", "�")
    return text.encode("utf-8")[:ACTUAL_OUTPUT_BYTES].decode("utf-8", "ignore")


def stderr_text(tail):
    # 마지막 4KB만 남긴 것이라 첫 글자가 잘려 있을 수 있다. 바꾼 글자 때문에 길어지면 앞을 다시 자른다.
    text = tail.decode("utf-8", "replace").replace("\x00", "�")
    return text.encode("utf-8")[-STDERR_TAIL_BYTES:].decode("utf-8", "ignore")


def main():
    harden()
    request_fd = os.memfd_create("request")
    load_request_in_child(request_fd)

    frames = Frames(request_fd)
    header = json.loads(frames.read(*frames.next()))
    cpu_limit_ms = header["cpuTimeLimitMs"]
    memory_limit_mb = header["memoryLimitMb"]
    code = frames.read(*frames.next())
    if header["pytest"]:
        test_files = {"public": frames.read(*frames.next()), "hidden": frames.read(*frames.next())}
    first_passed = None
    for _ in range(header["count"]):
        no = int(frames.read(*frames.next()))
        if header["pytest"]:
            name = frames.read(*frames.next()).decode()
            side = frames.read(*frames.next()).decode()
            # 그 케이스의 테스트 파일만 둔다. 공개 케이스를 도는 학생 코드가 비공개 테스트를 읽지 못하게 한다.
            target = (
                {"solution.py": code, f"test_{side}.py": test_files[side]},
                [PYTEST_CASE, f"test_{side}.py::{name}"],
            )
            run = run_case(*target, (), cpu_limit_ms, memory_limit_mb)
            verdict = judge_pytest(run, cpu_limit_ms, memory_limit_mb)
            if verdict == "AC" and first_passed is None:
                first_passed = target
        else:
            input_span = frames.next()
            expected_span = frames.next()
            run = run_case({"main.py": code}, ["main.py"], frames.chunks(*input_span), cpu_limit_ms, memory_limit_mb)
            verdict = judge(run, frames.chunks(*expected_span), cpu_limit_ms, memory_limit_mb)
        result = {
            "no": no,
            "verdict": verdict,
            "cpuTimeMs": run["cpu_ms"],
            "memoryKb": run["memory_kb"],
            "actualOutput": actual_output(run["stdout"]),
            # 코드 실행(SUB-08)이 학생에게 보여 준다. 제출 채점에서는 judge-worker가 싣지 않는다.
            "stderr": stderr_text(run["stderr_tail"]),
        }
        del run
        # 케이스마다 바로 내보낸다. 컨테이너가 도중에 죽어도 judge-worker가 끝난 케이스까지는 읽는다.
        print(json.dumps(result), flush=True)
    if header["pytest"]:
        # 통과한 테스트를 반드시 실패하게 만들어 다시 돌린다. 그래도 통과면 학생 코드가 결과를 조작한 것이다.
        suspected = first_passed is not None and (
            run_case(*first_passed, (b"must-fail",), cpu_limit_ms, memory_limit_mb)["exit_code"] == PYTEST_PASSED
        )
        print(json.dumps({"tamperSuspected": suspected}), flush=True)


if __name__ == "__main__":
    try:
        main()
    except SystemExit:
        raise
    except BaseException:
        traceback.print_exc()
        sys.exit(EXIT_INTERNAL)
