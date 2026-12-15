"""pytest 문제의 케이스 하나를 실행한다. run.py가 /work에서 `pytest_case.py 파일::함수`로 띄운다.

표준 출력에는 실패 메시지만 쓴다. 학생 코드와 테스트의 출력은 표준 에러로 돌린다.
종료 코드: 10 통과, 11 단언 실패, 12 그 밖의 오류. 0이면 학생 코드가 프로세스를 끝낸 것이고,
1이면 이 스크립트가 예외로 죽은 것이다. 둘 다 판정 코드와 겹치지 않게 한다.
표준 입력이 b"must-fail"이면 테스트가 끝난 뒤 반드시 실패시킨다. 그래도 10이면 조작이다.
"""

import os
import sys

os.environ["PYTEST_DISABLE_PLUGIN_AUTOLOAD"] = "1"

import pytest

PASSED, FAILED, ERROR = 10, 11, 12


class Outcome:
    def __init__(self, must_fail):
        self.must_fail = must_fail
        self.code = ERROR
        self.text = ""
        self.skipped = False

    @pytest.hookimpl(wrapper=True)
    def pytest_pyfunc_call(self, pyfuncitem):
        result = yield
        assert not self.must_fail
        return result

    def pytest_exception_interact(self, node, call, report):
        wrong = call.excinfo.errisinstance((AssertionError, pytest.fail.Exception))
        self.code = FAILED if wrong else ERROR
        text = call.excinfo.exconly()
        if report.when == "collect":
            # 수집 실패의 메시지는 pytest 내부 traceback으로 시작한다. 원인 줄(E)만 남긴다.
            text = "\n".join(l[4:] for l in str(report.longrepr).splitlines() if l.startswith("E   ")) or text
        self.text = text

    def pytest_runtest_logreport(self, report):
        if report.when == "call" and report.passed:
            self.code = PASSED
        self.skipped = self.skipped or report.skipped


def main():
    # 인자로 받으면 학생 코드가 sys.argv로 알아챈다. 읽고 나서 표준 입력을 비운다.
    must_fail = sys.stdin.buffer.read() == b"must-fail"
    os.dup2(os.open(os.devnull, os.O_RDONLY), 0)
    out = os.dup(1)
    os.dup2(2, 1)
    outcome = Outcome(must_fail)
    # -x: 값이 여러 개인 테스트(parametrize)에서 앞의 실패를 뒤의 통과가 덮지 않게 한다.
    status = pytest.main(["-x", "-s", "--noconftest", "--rootdir=/work", "-p", "no:cacheprovider", "-p", "no:terminal",
                 "-p", "no:faulthandler", sys.argv[1]], plugins=[outcome])
    if outcome.code == PASSED and (status != 0 or outcome.skipped):
        # 값이 여러 개인 테스트에서 일부만 통과하고 나머지를 건너뛰었거나 도중에 멈췄다.
        outcome.code = ERROR
    try:
        sys.stdout.flush()
    except Exception:
        pass  # 학생 코드가 표준 출력을 닫거나 바꿔 뒀다
    if outcome.code != PASSED:
        text = outcome.text or "테스트를 끝까지 실행하지 못했습니다"
        os.write(out, text.encode("utf-8", "replace")[:4096])
        if outcome.code == ERROR:
            # run.py가 표준 에러의 마지막 줄로 MemoryError(MLE)를 가린다.
            os.write(2, b"\n" + text.encode("utf-8", "replace")[-1024:] + b"\n")
    os._exit(outcome.code)


main()
