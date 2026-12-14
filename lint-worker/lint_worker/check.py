"""뽑은 태그를 문제의 정책과 대조한다. 규칙은 README.md."""

import ast

from .extract import TAG, UNSHADOWED, TooDeep, extract

ALWAYS_BANNED = frozenset("call:" + name for name in UNSHADOWED)  # 계약: 어느 방식에서도 항상 금지
MAX_FINDINGS = 100  # 금지 요소를 수천 번 쓴 제출이 근거 행을 수천 개 만들지 않게 한다
SNIPPET_MAX = 200  # 계약의 snippet maxLength
TAG_MAX = 200  # 식별자 길이에는 상한이 없다. 근거에 그대로 실으면 제출 하나가 결과 메시지를 수 MB로 만든다

# ALLOWLIST에서 따로 적지 않아도 허용되는 태그.
# 어디에나 나오는 기본 문법, 허용된 구문 없이는 나올 수 없는 보조 노드, 그리고 연산자 · match 패턴 전부.
BASELINE = frozenset(
    "syntax:" + name
    for name in (
        "Module Expr Pass Assign AugAssign AnnAssign Name Constant JoinedStr FormattedValue "
        "Attribute Subscript Slice Tuple List Dict Set BinOp UnaryOp BoolOp Compare Call "
        "If FunctionDef Return Import ImportFrom "
        "arguments arg keyword alias comprehension withitem ExceptHandler match_case"
    ).split()
) | {
    "syntax:" + cls.__name__
    for base in (ast.operator, ast.unaryop, ast.boolop, ast.cmpop, ast.pattern)
    for cls in base.__subclasses__()
}


def check(code, policy):
    """LintResult의 status · flagged · findings를 돌려준다.

    policy는 LintRequest.policy와 같은 모양이다. 계약에 맞지 않으면 ValueError.
    """
    if (
        not isinstance(policy, dict)
        or policy.get("mode") not in ("DENYLIST", "ALLOWLIST")
        or not all(
            isinstance(tags, list) and all(isinstance(tag, str) and TAG.fullmatch(tag) for tag in tags)
            for tags in (policy.get(key, []) for key in ("banned", "allowed", "required"))
        )
    ):
        raise ValueError("정책이 계약(lint-request.schema.json)과 다르다")

    try:
        found = extract(code)
    except SyntaxError:
        return {"status": "SKIPPED", "flagged": False, "findings": []}
    except TooDeep:
        # 실행될 수 있는 코드를 보지 못했다. SKIPPED(FLAG 없음)로 넘기면 깊게 중첩한 식 하나로 검사를 통째로 피할 수 있다.
        too_deep = {"kind": "BANNED", "tag": "syntax:TooDeep", "line": None, "col": None}
        return {"status": "DONE", "flagged": True, "findings": [too_deep]}

    allowlist = policy["mode"] == "ALLOWLIST"
    banned = ALWAYS_BANNED if allowlist else ALWAYS_BANNED | set(policy.get("banned", ()))
    # 필수로 건 요소는 허용 목록에 다시 적지 않아도 허용이다. 아니면 요구를 지킨 제출이 NOT_ALLOWED로 걸린다.
    allowed = BASELINE | set(policy.get("allowed", ())) | set(policy.get("required", ()))
    findings = []
    for line, col, tag, src in found:
        if _listed(tag, banned):
            kind = "BANNED"
        elif allowlist and not _listed(tag, allowed):
            kind = "NOT_ALLOWED"
        else:
            continue
        findings.append(
            {"kind": kind, "tag": tag[:TAG_MAX], "line": line, "col": col, "snippet": src[:SNIPPET_MAX]}
        )
        if len(findings) == MAX_FINDINGS:
            break

    # 위치가 없는 근거는 위에서 잘리지 않게 따로 붙인다.
    present = {tag for _, _, tag, _ in found}
    findings += [
        {"kind": "MISSING_REQUIRED", "tag": tag, "line": None, "col": None}
        for tag in dict.fromkeys(policy.get("required", ()))  # 같은 태그를 두 번 적어도 근거는 하나
        if not any(_listed(seen, {tag}) for seen in present)
    ]
    return {"status": "DONE", "flagged": bool(findings), "findings": findings}


def _listed(tag, tags):
    """뽑은 태그가 정책 목록에 걸리는가. import:os는 import:os.path 같은 하위 모듈에도 걸린다."""
    while tag not in tags:
        if not tag.startswith("import:") or "." not in tag:
            return False
        tag = tag.rpartition(".")[0]
    return True
