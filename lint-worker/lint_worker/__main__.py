"""python -m lint_worker                              lint.queue를 소비한다
python -m lint_worker check 파일 [--policy 정책.json]   큐 없이 파일 하나를 검사해 결과 JSON을 출력한다
"""

import argparse
import json
import pathlib


def main():
    parser = argparse.ArgumentParser(prog="python -m lint_worker", description="AutoTA 허용 요소 검사기")
    commands = parser.add_subparsers(dest="command")
    check_command = commands.add_parser("check", help="큐 없이 파일 하나를 검사한다")
    check_command.add_argument("file", type=pathlib.Path, help="검사할 Python 파일(UTF-8)")
    check_command.add_argument(
        "--policy", type=pathlib.Path, help="LintRequest.policy와 같은 모양의 JSON 파일. 없으면 금지 목록이 빈 DENYLIST"
    )
    args = parser.parse_args()

    if args.command == "check":
        from .check import check  # pika 없이도 돌게 여기서 가져온다

        policy = json.loads(args.policy.read_text("utf-8")) if args.policy else {"mode": "DENYLIST"}
        # newline="": 줄바꿈을 바꾸지 않고 큐로 올 때와 같은 문자열을 넘긴다.
        with open(args.file, encoding="utf-8", newline="") as f:
            print(json.dumps(check(f.read(), policy), indent=2))
    else:
        from .worker import run

        run()


if __name__ == "__main__":
    main()
