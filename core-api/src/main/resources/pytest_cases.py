# 표준 입력의 테스트 코드에서 최상위 test_ 함수 이름을 정의 순서대로 뽑는다. 실행하지 않고 컴파일까지만 한다.
# 결과는 JSON 한 줄이고 PytestCaseExtractor가 읽는다. 안내 문구는 그쪽에서 만든다.
import ast
import json
import sys


def extract(source):
    try:
        tree = ast.parse(source, feature_version=(3, 12))  # 채점 이미지의 Python 버전
        # 함수 밖의 return처럼 구문 분석은 지나가지만 import할 수 없는 코드를 거른다. 컴파일만 하고 실행하지 않는다.
        compile(tree, "test", "exec", dont_inherit=True)
    except SyntaxError as e:
        return {"errorLine": e.lineno or 1, "error": e.msg}
    except (ValueError, RecursionError, MemoryError):
        return {"unreadable": True}
    return {"names": [n.name for n in tree.body if isinstance(n, ast.FunctionDef) and n.name.startswith("test_")]}


print(json.dumps(extract(sys.stdin.buffer.read())))
