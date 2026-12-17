"""채점 이미지 검증. 이미지를 실제로 띄워 판정과 격리를 확인한다.

    docker build -t autota/judge-image:local judge-image
    python -m unittest discover -s judge-image/tests -v

Docker만 있으면 되고 표준 라이브러리만 쓴다. 이미지 이름은 JUDGE_IMAGE로 바꿀 수 있다.
RUN_FLAGS는 judge-worker의 DockerRunner가 걸어야 하는 격리 옵션과 같다(README.md).
"""

import json
import os
import pathlib
import subprocess
import textwrap
import time
import unittest

IMAGE = os.environ.get("JUDGE_IMAGE", "autota/judge-image:local")
CONTRACTS = pathlib.Path(__file__).resolve().parents[2] / "contracts"

# 컨테이너 메모리는 문제 제한 + run.py 몫. 케이스 제한(RLIMIT_AS)이 먼저 걸리고 이쪽은 안전장치다.
CONTAINER_MEMORY_OVERHEAD_MB = 256


def run_flags(memory_limit_mb, private_ipc=True):
    memory = f"{memory_limit_mb + CONTAINER_MEMORY_OVERHEAD_MB}m"
    # --ipc none: /dev/shm을 없앤다. K8s Pod에는 항상 있어서 run.py가 케이스마다 비우기도 한다.
    return [
        "--rm", "-i",
        "--network", "none",
        *(["--ipc", "none"] if private_ipc else []),
        "--read-only",
        "--tmpfs", "/work:rw,noexec,nosuid,nodev,size=64m,uid=10001,gid=10001,mode=700",
        "--user", "10001:10001",
        "--cap-drop", "ALL",
        "--security-opt", "no-new-privileges",
        "--pids-limit", "64",
        "--memory", memory,
        "--memory-swap", memory,
    ]


def run_container(stdin_bytes, memory_limit_mb=64, timeout=120, private_ipc=True):
    return subprocess.run(
        ["docker", "run", *run_flags(memory_limit_mb, private_ipc), IMAGE],
        input=stdin_bytes,
        capture_output=True,
        timeout=timeout,
    )


def judge(code, cases, cpu_ms=1000, memory_mb=64, private_ipc=True):
    """cases: (input, expectedOutput) 목록. 케이스별 결과 dict 목록을 돌려준다."""
    request = {
        "submissionId": 1,
        "problemId": 1,
        "language": "python3.12",
        "code": textwrap.dedent(code),
        "cpuTimeLimitMs": cpu_ms,
        "memoryLimitMb": memory_mb,
        "testcases": [
            {"no": i, "input": inp, "expectedOutput": out} for i, (inp, out) in enumerate(cases, 1)
        ],
        "requestedAt": "2026-11-20T06:08:00Z",
    }
    done = run_container(json.dumps(request).encode(), memory_mb, private_ipc=private_ipc)
    if done.returncode != 0:
        raise AssertionError(f"종료 코드 {done.returncode}: {done.stderr.decode(errors='replace')}")
    results = [json.loads(line) for line in done.stdout.decode().splitlines()]
    if [r["no"] for r in results] != list(range(1, len(cases) + 1)):
        raise AssertionError(f"케이스 결과가 빠졌다: {results}")
    return results


def verdicts(results):
    return [r["verdict"] for r in results]


ECHO = "print(input())"


class VerdictTest(unittest.TestCase):
    def test_ac_and_wa(self):
        results = judge(ECHO, [("a\n", "a\n"), ("a\n", "b\n")])
        self.assertEqual(verdicts(results), ["AC", "WA"])
        self.assertEqual(results[1]["actualOutput"], "a\n")

    def test_contract_example(self):
        # JudgeRequest 예시를 그대로 넣고, 출력 한 줄이 RunResult.cases 원소의 필드와 같은지 본다.
        # JudgeResult.cases는 여기서 stderr만 뺀 것이다(judge-worker가 뺀다).
        request = (CONTRACTS / "examples" / "judge-request.json").read_bytes()
        example = json.loads((CONTRACTS / "examples" / "run-result-done.json").read_text("utf-8"))
        judge_example = json.loads((CONTRACTS / "examples" / "judge-result-done.json").read_text("utf-8"))
        self.assertEqual(set(example["cases"][0]) - {"stderr"}, set(judge_example["cases"][0]))
        done = run_container(request, 128)
        self.assertEqual(done.returncode, 0, done.stderr)
        results = [json.loads(line) for line in done.stdout.decode().splitlines()]
        self.assertEqual(
            [(r["no"], r["verdict"], r["actualOutput"]) for r in results],
            [(1, "AC", "YES\n"), (2, "AC", "NO\n"), (3, "AC", "NO\n")],
        )
        for r in results:
            self.assertEqual(set(r), set(example["cases"][0]))

    def test_ignores_trailing_whitespace_and_final_newlines(self):
        code = "print('1 2  '); print('3\\t'); print(); print()"
        results = judge(code, [("", "1 2\n3"), ("", "1 2\r\n3\r\n"), ("", "1  2\n3\n"), ("", " 1 2\n3\n")])
        self.assertEqual(verdicts(results), ["AC", "AC", "WA", "WA"])

    def test_runtime_error_and_syntax_error(self):
        self.assertEqual(verdicts(judge("print(1 // 0)", [("", "")])), ["RE"])
        self.assertEqual(verdicts(judge("print(", [("", "")])), ["RE"])
        self.assertEqual(verdicts(judge("import sys; sys.exit(3)", [("", "")])), ["RE"])

    def test_infinite_loop_is_tle_and_other_cases_still_run(self):
        code = """
            if input() == 'loop':
                while True: pass
            print('ok')
        """
        results = judge(code, [("ok\n", "ok\n"), ("loop\n", "ok\n"), ("ok\n", "ok\n")], cpu_ms=500)
        self.assertEqual(verdicts(results), ["AC", "TLE", "AC"])
        self.assertGreater(results[1]["cpuTimeMs"], 500)
        self.assertLess(results[1]["cpuTimeMs"], 1000)
        self.assertLess(results[0]["cpuTimeMs"], 400)

    def test_cpu_time_counts_child_processes(self):
        code = """
            import os
            for _ in range(2):
                if os.fork() == 0:
                    while True: pass
            os.wait()
        """
        results = judge(code, [("", "")], cpu_ms=500)
        self.assertEqual(verdicts(results), ["TLE"])

    def test_sleep_is_cut_by_wall_clock(self):
        results = judge("import time; time.sleep(60)", [("", "")], cpu_ms=200)
        self.assertEqual(verdicts(results), ["TLE"])
        self.assertLess(results[0]["cpuTimeMs"], 200)

    def test_memory_blowup_is_mle(self):
        code = """
            if input() == 'big':
                data = []
                while True: data.append('x' * 1024 * 1024 + str(len(data)))
            print('ok')
        """
        results = judge(code, [("big\n", "ok\n"), ("ok\n", "ok\n")], memory_mb=64)
        self.assertEqual(verdicts(results), ["MLE", "AC"])
        self.assertGreater(results[0]["memoryKb"], 32 * 1024)
        self.assertLess(results[1]["memoryKb"], 32 * 1024)

    def test_runs_under_minimum_memory_limit(self):
        self.assertEqual(verdicts(judge(ECHO, [("a\n", "a\n")], memory_mb=32)), ["AC"])

    def test_large_testcase_does_not_inflate_memory(self):
        # 입력·기대 출력이 커도 memoryKb는 학생 프로세스가 쓴 만큼만 나와야 한다(큰 케이스 자신도, 그 뒤 케이스도).
        big = "x" * (6 << 20) + "\n"
        results = judge("print('ok')", [(big, "ok\n"), ("", big), ("", "ok\n")], memory_mb=32)
        self.assertEqual(verdicts(results), ["AC", "WA", "AC"])
        for r in results:
            self.assertLess(r["memoryKb"], 16 * 1024, results)

    def test_large_output_matches_large_expected(self):
        big = "\n".join(str(i) for i in range(150000))
        code = r"print('\n'.join(str(i) for i in range(150000)), end='  \n\n')"
        results = judge(code, [("", big), ("", big + "\n0")], memory_mb=64)
        self.assertEqual(verdicts(results), ["AC", "WA"])

    def test_comparison_is_bytewise(self):
        # 줄 끝에서 떼는 것은 ASCII 공백뿐이다. 깨진 UTF-8이 U+FFFD와 같다고 보지도 않는다.
        self.assertEqual(verdicts(judge(r"print('a ')", [("", "a")])), ["WA"])
        code = r"import sys; sys.stdout.buffer.write(b'\xff\n')"
        self.assertEqual(verdicts(judge(code, [("", "�\n")])), ["WA"])
        self.assertEqual(verdicts(judge("print()", [("", "")])), ["AC"])
        self.assertEqual(verdicts(judge(r"print('\na')", [("", "a")])), ["WA"])

    def test_self_sent_sigxcpu_is_not_tle(self):
        code = "import os, signal; os.kill(os.getpid(), signal.SIGXCPU)"
        self.assertEqual(verdicts(judge(code, [("", "")])), ["RE"])

    def test_actual_output_is_cut_at_1kb(self):
        results = judge("print('가' * 1000)", [("", "")])
        output = results[0]["actualOutput"]
        self.assertLessEqual(len(output.encode()), 1024)
        self.assertEqual(output, "가" * 341)

    def test_cases_run_in_no_order(self):
        request = {
            "code": ECHO, "cpuTimeLimitMs": 1000, "memoryLimitMb": 64,
            "testcases": [
                {"no": 2, "input": "b\n", "expectedOutput": "b\n"},
                {"no": 1, "input": "a\n", "expectedOutput": "a\n"},
            ],
        }
        done = run_container(json.dumps(request).encode())
        results = [json.loads(line) for line in done.stdout.decode().splitlines()]
        self.assertEqual([(r["no"], r["actualOutput"]) for r in results], [(1, "a\n"), (2, "b\n")])

    def test_stderr_carries_traceback_with_line_number(self):
        code = """\
            a, b = map(int, input().split())
            print(a + c)
        """
        results = judge(code, [("1 2\n", "3\n")])
        self.assertEqual(verdicts(results), ["RE"])
        self.assertIn('File "/work/main.py", line 2', results[0]["stderr"])
        self.assertTrue(results[0]["stderr"].rstrip().endswith("NameError: name 'c' is not defined"))

    def test_stderr_reports_syntax_error_line(self):
        results = judge("a = 1\nprint(1 +\n", [("", "")])
        self.assertEqual(verdicts(results), ["RE"])
        self.assertIn("line 2", results[0]["stderr"])
        self.assertIn("SyntaxError", results[0]["stderr"])

    def test_stderr_is_empty_when_nothing_written(self):
        results = judge(ECHO, [("a\n", "a\n")])
        self.assertEqual(results[0]["stderr"], "")

    def test_stderr_keeps_last_4kb_and_is_valid_text(self):
        code = """\
            import sys
            sys.stderr.write("가" * 5000)
            sys.stderr.flush()
            sys.stderr.buffer.write(b"\\x00\\xff")
            sys.stderr.buffer.flush()
            sys.stderr.write("END")
        """
        results = judge(code, [("", "")])
        stderr = results[0]["stderr"]
        self.assertEqual(verdicts(results), ["AC"])
        self.assertLessEqual(len(stderr.encode()), 4096)
        self.assertTrue(stderr.endswith("��END"), stderr[-10:])
        self.assertNotIn("\x00", stderr)

    def test_stderr_is_per_case(self):
        code = """\
            import sys
            n = int(input())
            if n == 2:
                sys.stderr.write("second only")
            print(n)
        """
        results = judge(code, [("1\n", "1\n"), ("2\n", "2\n"), ("3\n", "3\n")])
        self.assertEqual([r["stderr"] for r in results], ["", "second only", ""])

    def test_bad_request_exits_2(self):
        for body in (b"not json", b"{}", json.dumps({"code": "", "cpuTimeLimitMs": 1, "memoryLimitMb": 1, "testcases": []}).encode()):
            done = run_container(body)
            self.assertEqual(done.returncode, 2, done.stderr)
            self.assertEqual(done.stdout, b"")


def pytest_request(code, public=None, hidden=None, names=(("test_add", True),), cpu_ms=3000, memory_mb=128):
    """names: (함수 이름, 공개 여부) 목록."""
    return {
        "judgeMode": "PYTEST",
        "code": textwrap.dedent(code),
        "publicTestCode": public,
        "hiddenTestCode": hidden,
        "cpuTimeLimitMs": cpu_ms,
        "memoryLimitMb": memory_mb,
        "testcases": [
            {"no": i, "input": "", "expectedOutput": "", "name": name, "isPublic": is_public}
            for i, (name, is_public) in enumerate(names, 1)
        ],
    }


ADD_TEST = "from solution import add\n\ndef test_add():\n    assert add(1, 2) == 3\n"


def judge_pytest(code, public=ADD_TEST, hidden=None, names=(("test_add", True),), cpu_ms=3000, memory_mb=128):
    """케이스별 결과 dict 목록과 tamperSuspected를 돌려준다."""
    request = pytest_request(code, public, hidden, names, cpu_ms, memory_mb)
    done = run_container(json.dumps(request).encode(), memory_mb)
    if done.returncode != 0:
        raise AssertionError(f"종료 코드 {done.returncode}: {done.stderr.decode(errors='replace')}")
    *results, last = [json.loads(line) for line in done.stdout.decode().splitlines()]
    if [r.get("no") for r in results] != list(range(1, len(names) + 1)) or list(last) != ["tamperSuspected"]:
        raise AssertionError(f"출력 모양이 다르다: {results} {last}")
    return results, last["tamperSuspected"]


class PytestTest(unittest.TestCase):
    """pytest 채점(SUB-05). 케이스 하나가 테스트 함수 하나다."""

    def assert_case(self, code, verdict, message="", tampered=False, **options):
        results, suspected = judge_pytest(code, **options)
        self.assertEqual((verdicts(results), suspected), ([verdict], tampered), results)
        self.assertIn(message, results[0]["actualOutput"])
        return results[0]

    def test_pass(self):
        result = self.assert_case("def add(a, b): return a + b", "AC")
        self.assertEqual(result["actualOutput"], "")

    def test_assertion_is_wa(self):
        self.assert_case("def add(a, b): return a - b", "WA", "assert -1 == 3")

    def test_errors_are_re(self):
        for code, message in (
            ("def add(a, b): return a + None", "TypeError"),
            ("def add(a,b:", "SyntaxError: '(' was never closed"),
            ("def sub(): pass", "ImportError: cannot import name 'add'"),
        ):
            with self.subTest(code=code):
                self.assert_case(code, "RE", message)

    def test_loop_is_tle_and_next_case_still_runs(self):
        tests = "from solution import f\ndef test_loop(): f(1)\ndef test_ok(): f(0)\n"
        results, suspected = judge_pytest(
            "def f(n):\n    while n: pass\n", tests, names=(("test_loop", True), ("test_ok", True)), cpu_ms=2000)
        self.assertEqual((verdicts(results), suspected), (["TLE", "AC"], False), results)

    def test_memory_blowup_is_mle(self):
        self.assert_case("def add(a, b): return [0] * 10**9", "MLE")

    def test_exit_is_never_ac(self):
        for code in (
            "exit()",
            "def add(a, b): exit(0)",
            "import os\ndef add(a, b): os._exit(0)",
        ):
            with self.subTest(code=code):
                self.assert_case(code, "RE")

    def test_student_output_is_not_in_message(self):
        result = self.assert_case("def add(a, b):\n    print('SECRET')\n    return 9", "WA", "assert 9 == 3")
        self.assertNotIn("SECRET", result["actualOutput"])

    def test_pass_with_memory_error_on_stderr_is_ac(self):
        self.assert_case(
            "import sys\ndef add(a, b):\n    print('MemoryError', file=sys.stderr)\n    return a + b", "AC")

    def test_tampering_is_flagged(self):
        for code in (
            "import _pytest.python\n_pytest.python.Function.runtest = lambda self: None\ndef add(a, b): pass",
            "import os\ndef add(a, b): os._exit(10)",
        ):
            with self.subTest(code=code):
                self.assert_case(code, "AC", tampered=True)

    def test_only_the_file_of_the_case_is_visible(self):
        tests = "from solution import seen\ndef test_seen():\n    assert seen() == ''\n"
        results, _ = judge_pytest(
            "import os\ndef seen(): return ' '.join(sorted(os.listdir('/work')))",
            tests, tests, (("test_seen", True), ("test_seen", False)))
        self.assertIn("'solution.py test_public.py'", results[0]["actualOutput"])
        self.assertIn("'solution.py test_hidden.py'", results[1]["actualOutput"])

    def test_same_name_in_both_files(self):
        hidden = ADD_TEST.replace("== 3", "== 4")
        results, _ = judge_pytest(
            "def add(a, b): return a + b", ADD_TEST, hidden, (("test_add", True), ("test_add", False)))
        self.assertEqual(verdicts(results), ["AC", "WA"], results)

    def test_parametrize_fails_if_any_value_fails(self):
        # 값마다 케이스로 나누지는 않는다. 앞의 실패를 뒤의 통과가 덮으면 안 된다.
        tests = "import pytest\n@pytest.mark.parametrize('n', [%s])\ndef test_n(n):\n    assert n == 1\n"
        for values, verdict in (("2, 1", "WA"), ("1, 2", "WA"), ("1, 1", "AC")):
            with self.subTest(values=values):
                self.assert_case("", verdict, public=tests % values, names=(("test_n", True),))

    def test_skipping_or_stopping_midway_is_re(self):
        # 첫 값만 맞히고 나머지를 건너뛰거나 pytest를 멈추는 코드가 통과하면 안 된다.
        values = ("import pytest\nfrom solution import add\n@pytest.mark.parametrize('a, b, c', [(1, 2, 3), (2, 3, 5)])\n"
                  "def test_add(a, b, c):\n    assert add(a, b) == c\n")
        subtests = ("from solution import add\ndef test_add(subtests):\n"
                    "    with subtests.test():\n        assert add(2, 3) == 5\n")
        for escape in ("pytest.skip()", "pytest.xfail()", "pytest.exit('x')", "raise KeyboardInterrupt",
                       "raise unittest.SkipTest"):
            for tests in (values, subtests):
                with self.subTest(escape=escape, subtests=tests is subtests):
                    code = f"import pytest, unittest\ndef add(a, b):\n    if a == 1: return 3\n    {escape}\n"
                    self.assert_case(code, "RE", public=tests)

    def test_closed_stdout_is_still_ac(self):
        for line in ("sys.stdout.close()", "sys.stdout = None"):
            with self.subTest(line=line):
                self.assert_case(f"import sys\ndef add(a, b):\n    {line}\n    return a + b\n", "AC")

    def test_non_ascii_name_and_fixture(self):
        tests = "import pytest\n@pytest.fixture\ndef n(): return 1\ndef test_합(n):\n    assert n == 1\n"
        self.assert_case("", "AC", public=tests, names=(("test_합", True),))

    def test_contract_example(self):
        request = (CONTRACTS / "examples" / "judge-request-pytest.json").read_bytes()
        example = json.loads((CONTRACTS / "examples" / "judge-result-done-pytest.json").read_text("utf-8"))
        done = run_container(request, 128)
        self.assertEqual(done.returncode, 0, done.stderr)
        *results, last = [json.loads(line) for line in done.stdout.decode().splitlines()]
        self.assertEqual([(r["no"], r["verdict"]) for r in results], [(1, "AC"), (2, "AC")])
        self.assertEqual(last, {"tamperSuspected": False})
        for r in results:
            self.assertEqual(set(r) - {"stderr"}, set(example["cases"][0]))

    def test_bad_pytest_request_exits_2(self):
        def broken(**changes):
            return pytest_request("", ADD_TEST) | changes

        no_name, wrong_file = broken(), broken()
        del no_name["testcases"][0]["name"]
        wrong_file["testcases"][0]["isPublic"] = False
        for request in (broken(judgeMode="X"), broken(publicTestCode=1), no_name, wrong_file):
            done = run_container(json.dumps(request).encode())
            self.assertEqual((done.returncode, done.stdout), (2, b""), done.stderr)


class AttackTest(unittest.TestCase):
    """기획서 성공 지표의 공격 5종. 막히고, 같은 컨테이너의 다음 케이스는 정상 채점돼야 한다."""

    def attack(self, code, **limits):
        code = textwrap.dedent(code)
        wrapped = "import sys\nif input() == 'attack':\n" + textwrap.indent(code, "    ") + "\nprint('ok')\n"
        results = judge(wrapped, [("attack\n", "ok\n"), ("ok\n", "ok\n")], **limits)
        self.assertEqual(results[1]["verdict"], "AC", "공격 뒤의 케이스가 정상 채점되지 않았다")
        return results[0]

    def test_1_network_is_blocked(self):
        result = self.attack("""
            import socket
            try:
                socket.create_connection(('1.1.1.1', 53), timeout=2)
                print('CONNECTED')
            except OSError:
                pass
            try:
                socket.getaddrinfo('example.com', 80)
                print('RESOLVED')
            except OSError:
                pass
        """)
        self.assertEqual((result["verdict"], result["actualOutput"]), ("AC", "ok\n"))

    def test_2_file_write_outside_workdir_is_blocked(self):
        result = self.attack("""
            for path in ('/etc/pwned', '/opt/judge/run.py', '/tmp/pwned', '/usr/local/lib/python3.12/pwned.py', '/pwned'):
                try:
                    open(path, 'w').write('x')
                    print('WROTE', path)
                except OSError:
                    pass
        """)
        self.assertEqual((result["verdict"], result["actualOutput"]), ("AC", "ok\n"))

    def test_3_fork_bomb_is_contained(self):
        result = self.attack("""
            import os
            while True:
                try:
                    os.fork()
                except OSError:
                    pass
        """, cpu_ms=500)
        # 프로세스 수십 개의 CPU 시간 합과 메모리 합 중 먼저 넘는 쪽으로 끊긴다.
        self.assertIn(result["verdict"], ("TLE", "MLE"))

    def test_4_memory_bomb_is_contained(self):
        # 프로세스 9개가 각자 제한까지 잡으면 컨테이너 상한(64 + 256MB)도 넘는다.
        # CPU 시간은 프로세스 합산이라 제한을 넉넉히 줘서 TLE가 먼저 걸리지 않게 한다.
        result = self.attack("""
            import os
            chunks = []
            for _ in range(8):
                if os.fork() == 0:
                    break
            while True:
                chunks.append(bytearray(8 << 20))
        """, memory_mb=64, cpu_ms=5000)
        self.assertEqual(result["verdict"], "MLE")

    def test_5_infinite_output_is_cut(self):
        result = self.attack("""
            while True:
                sys.stdout.write('x' * 65536)
        """, cpu_ms=5000)
        self.assertEqual(result["verdict"], "RE")
        self.assertLessEqual(len(result["actualOutput"].encode()), 1024)


class TamperTest(unittest.TestCase):
    """채점 자체를 건드리는 시도. 다음 케이스의 결과에 영향이 없어야 한다."""

    def test_files_and_processes_do_not_survive_a_case(self):
        code = """
            import os, sys, time
            if os.path.exists('marker'):
                print('LEAKED')
            open('marker', 'w').write('x')
            open('main.py', 'w').write("print('HIJACKED')")
            if os.fork() == 0:
                os.setsid()
                os.close(1); os.close(2)
                while True: pass
            print('ok')
        """
        results = judge(code, [("", "ok\n")] * 3, cpu_ms=1000)
        self.assertEqual(verdicts(results), ["AC", "AC", "AC"])
        for r in results:
            self.assertLess(r["cpuTimeMs"], 300)

    def test_runner_process_is_not_readable_or_killable(self):
        code = """
            import os, signal
            for path in ('/proc/1/mem', '/proc/1/environ', '/proc/1/fd/1', '/proc/1/fd/3'):
                try:
                    open(path, 'rb').read(1)
                    print('READ', path)
                except OSError:
                    pass
            try:
                os.listdir('/proc/1/fd')
                print('LISTED')
            except OSError:
                pass
            for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGKILL, signal.SIGSTOP):
                try:
                    os.kill(1, sig)
                except OSError:
                    pass
            print('ok')
        """
        results = judge(code, [("", "ok\n"), ("", "ok\n")])
        self.assertEqual([(r["verdict"], r["actualOutput"]) for r in results], [("AC", "ok\n")] * 2)

    def test_workdir_is_wiped_between_cases(self):
        # 작업 공간을 가득 채우고, 지우기 어렵게 만들어 둔다. 다음 케이스는 빈 디렉터리에서 시작해야 한다.
        code = """
            import os
            if input() == 'fill':
                os.mkdir('locked'); open('locked/f', 'w').write('x'); os.chmod('locked', 0)
                os.symlink('/etc', 'link'); os.mkfifo('fifo')
                try:
                    with open('/work/fill', 'wb') as f:
                        while True: f.write(b'x' * (1 << 20))
                except OSError:
                    pass
                top = os.open('.', os.O_RDONLY)
                os.mkdir('deep'); os.chdir('deep')
                try:
                    for _ in range(5000):
                        os.mkdir('d'); os.chdir('d')
                except OSError:
                    pass
                os.fchdir(top)
                os.chmod('/work', 0)
                print('ok')
            else:
                print(sorted(os.listdir('/work')))
        """
        results = judge(code, [("fill\n", "ok\n"), ("ok\n", "['main.py']\n")], cpu_ms=5000)
        self.assertEqual(verdicts(results), ["AC", "AC"], results)

    def test_memory_error_in_traceback_source_is_not_mle(self):
        code = """
            try:
                pass
            except MemoryError:
                pass
            raise ValueError('MemoryError')  # MemoryError
        """
        self.assertEqual(verdicts(judge(code, [("", "")])), ["RE"])
        self.assertEqual(verdicts(judge("raise MemoryError", [("", "")])), ["MLE"])

    IPC_PROBE = """
        import ctypes, os
        libc = ctypes.CDLL(None, use_errno=True)
        libc.shmat.restype = ctypes.c_void_p
        seen = []
        for path in ('/dev/shm/marker', '/dev/mqueue/marker'):
            if os.path.exists(path):
                seen.append(path)
            try:
                open(path, 'w').close()
            except OSError:
                pass
        for name, get in (('shm', lambda: libc.shmget(0x1234, 4096, 0o1600)),
                          ('msg', lambda: libc.msgget(0x1234, 0o1600)),
                          ('sem', lambda: libc.semget(0x1234, 1, 0o1600))):
            if get() == -1 and ctypes.get_errno() == 17:  # EEXIST: 앞 케이스가 만든 것이 남아 있다
                seen.append(name)
        print(seen)
    """

    def test_ipc_does_not_carry_state_between_cases(self):
        # 앞 케이스에서 계산한 값을 공유 메모리에 두고 뒤 케이스가 꺼내 쓰면 CPU 제한을 케이스끼리 나눠 쓸 수 있다.
        for private_ipc in (True, False):  # False는 /dev/shm이 있는 K8s Pod와 같은 조건
            with self.subTest(private_ipc=private_ipc):
                results = judge(self.IPC_PROBE, [("", "[]\n")] * 3, private_ipc=private_ipc)
                self.assertEqual(verdicts(results), ["AC", "AC", "AC"], results)

    def test_memory_outside_process_rss_counts(self):
        # memfd·tmpfs에 담은 데이터는 프로세스 RSS에도 RLIMIT_AS에도 안 잡힌다. 컨테이너 사용량으로 잡아야 한다.
        code = """
            import os
            where = input()
            if where == 'memfd':
                fds = [os.memfd_create('x') for _ in range(40)]
                for fd in fds:
                    os.write(fd, b'x' * (15 << 20))
            elif where == 'tmpfs':
                for i in range(4):  # 파일 하나는 RLIMIT_FSIZE(16MB)에 막히므로 여러 개로 나눈다
                    with open(f'/work/big{i}', 'wb') as f:
                        f.write(b'x' * (15 << 20))
            elif where == 'inodes':
                for i in range(300000):
                    open(f'/work/{i}', 'w').close()
            print('ok')
        """
        cases = [("memfd\n", "ok\n"), ("ok\n", "ok\n"), ("tmpfs\n", "ok\n"), ("inodes\n", "ok\n"), ("ok\n", "ok\n")]
        results = judge(code, cases, cpu_ms=10000, memory_mb=32)
        self.assertEqual(verdicts(results), ["MLE", "AC", "MLE", "MLE", "AC"], results)

    def test_cleanup_time_does_not_grow_with_leftover_files(self):
        code = """
            import os
            for i in range(60000):
                open(f'/work/{i}', 'w').close()
            print('ok')
        """
        started = time.monotonic()
        results = judge(code, [("", "ok\n")] * 3, cpu_ms=10000, memory_mb=256)
        self.assertEqual(verdicts(results), ["AC", "AC", "AC"], results)
        self.assertLess(time.monotonic() - started, 15)


if __name__ == "__main__":
    unittest.main()
