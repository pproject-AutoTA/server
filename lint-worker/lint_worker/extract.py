"""제출 코드에서 요소 태그를 뽑는다. 코드를 실행하지 않고 구문 트리만 본다. 규칙은 README.md."""

import ast
import bisect
import io
import itertools
import re
import tokenize
import warnings

# 계약(contracts/lint-*.schema.json)이 받는 태그 모양. 맞지 않는 이름(한글 식별자 등)은 태그로 만들지 않는다.
TAG = re.compile(r"(import|call|syntax):[A-Za-z_][A-Za-z0-9_.]*")
# 파이썬이 줄을 나누는 기준. str.splitlines()는 폼피드 · U+2028에서도 나눠 줄 번호가 어긋난다.
_NEWLINE = re.compile(r"\r\n|\r|\n")

# 범위(모듈 · 함수 · 클래스)마다 {이름: 그 이름이 가리킬 수 있는 것들}을 모은다. 가리키는 것은 셋 중 하나다.
_DEFINED = ("def", None)  # 학생이 정의한 함수 · 클래스. 호출해도 태그가 없다.
_CALL = "call"  # ("call", 이름): 호출하면 call:이름. from m import a as b의 a, f = x.sort의 sort
_NAME = "name"  # ("name", 이름): f = sorted 같은 단순 대입. 한 단계만 되돌린다.

# 한 이름의 후보가 이보다 많으면 후보를 첫 호출 자리에 한 번만 낸다.
# 호출마다 다 내면 태그 수가 후보 수 x 호출 수가 되어, 64KB 제출 하나가 수천만 건을 만든다.
MAX_CANDIDATES = 16


class TooDeep(Exception):
    """중첩이 너무 깊어 구문 트리를 만들지 못했다. 문법 오류가 아니어서 실행될 수 있는 코드다."""


def extract(code):
    """(줄, 열, 태그, 그 줄의 코드)를 소스 순서로 돌려준다. 줄은 1부터, 열은 0부터 세는 문자 위치.

    파싱할 수 없으면 SyntaxError, 중첩이 너무 깊어 트리를 만들지 못하면 TooDeep.
    """
    tree, lines = _parse(code)
    found = []  # (줄, 바이트 열, 태그)
    name_calls = []  # 이름으로 부른 호출 (줄, 바이트 열, 이름, 그 자리에서 보이는 범위들). 순회가 끝난 뒤에 푼다.

    # 재귀로 돌면 2000항짜리 덧셈처럼 깊은 식에서 RecursionError가 난다.
    # 스택 원소: 노드, 물려받을 줄 · 열, 둘러싼 함수들 (이름, 메서드면 받는 쪽 이름들), 범위들 (바인딩, 클래스면 그 이름)
    stack = [(tree, 1, 0, (), (({}, None),))]
    while stack:
        node, line, col, funcs, scopes = stack.pop()
        if isinstance(node, ast.expr_context):
            continue
        # 연산자 · arguments · comprehension처럼 위치가 없는 노드는 부모의 위치를 쓴다.
        line, col = getattr(node, "lineno", line), getattr(node, "col_offset", col)
        found.append((line, col, "syntax:" + type(node).__name__))
        bindings, cls = scopes[-1]

        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            bindings.setdefault(node.name, set()).add(_DEFINED)
            if cls is None:
                funcs += ((node.name, None),)
            else:  # 메서드의 자기 호출은 self.이름(...)이나 클래스.이름(...)이다.
                first = (node.args.posonlyargs + node.args.args)[:1]
                funcs += ((node.name, {cls, *(a.arg for a in first)}),)
            scopes += (({}, None),)
        elif isinstance(node, ast.ClassDef):
            bindings.setdefault(node.name, set()).add(_DEFINED)
            scopes += (({}, node.name),)
        elif isinstance(node, ast.Import):
            found += [(a.lineno, a.col_offset, "import:" + a.name) for a in node.names]
        elif isinstance(node, ast.ImportFrom):
            if node.module:
                found.append((line, col, "import:" + node.module))
            for a in node.names:
                bindings.setdefault(a.asname or a.name, set()).add((_CALL, a.name))
        elif isinstance(node, (ast.Assign, ast.AnnAssign)):
            value = node.value
            for target in node.targets if isinstance(node, ast.Assign) else [node.target]:
                if not isinstance(target, ast.Name):
                    continue
                if isinstance(value, ast.Lambda):
                    bindings.setdefault(target.id, set()).add(_DEFINED)
                elif isinstance(value, ast.Name):
                    bindings.setdefault(target.id, set()).add((_NAME, value.id))
                elif isinstance(value, ast.Attribute):
                    bindings.setdefault(target.id, set()).add((_CALL, value.attr))
        elif isinstance(node, ast.Call):
            func = node.func
            if isinstance(func, ast.Attribute):
                # 속성 이름이 끝나는 자리에서 이름 길이만큼 앞. 여러 줄에 걸친 호출도 이름이 적힌 줄을 가리킨다.
                where = (func.end_lineno, max(func.end_col_offset - len(func.attr.encode()), 0))
                found.append((*where, "call:" + func.attr))
                if isinstance(func.value, ast.Name) and any(
                    name == func.attr and receivers and func.value.id in receivers for name, receivers in funcs
                ):
                    found.append((*where, "syntax:Recursion"))
            elif isinstance(func, ast.Name):
                name_calls.append((func.lineno, func.col_offset, func.id, scopes))
                if any(name == func.id and receivers is None for name, receivers in funcs):
                    found.append((func.lineno, func.col_offset, "syntax:Recursion"))

        stack += [(child, line, col, funcs, scopes) for child in ast.iter_child_nodes(node)]

    # 이름으로 부른 호출을 그 이름이 묶인 범위별로 모아, 후보를 한 번씩만 푼다.
    groups = {}  # (이름이 묶인 범위, 이름) -> (그 범위까지의 범위들, 부른 자리들)
    for line, col, name, scopes in name_calls:
        scopes = _bound(name, scopes)
        groups.setdefault((id(scopes[-1][0]) if scopes else None, name), (scopes, []))[1].append((line, col))
    aliased = {}  # 별칭을 한 단계 거친 후보 묶음. 여러 이름이 같은 묶음을 가리킬 수 있다.
    told = set()  # 한 번만 내기로 하고 이미 낸 묶음
    for (_, name), (scopes, sites) in sorted(groups.items(), key=lambda group: min(group[1][1])):
        direct, shared = _candidates(name, scopes, aliased)
        if len(direct) + sum(map(len, shared)) > MAX_CANDIDATES:
            sites = [min(sites)]
            shared = [part for part in shared if id(part) not in told]  # 앞선 호출에서 이미 낸 묶음은 다시 내지 않는다
            told.update(map(id, shared))
        tags = ["call:" + target for part in (direct, *shared) for target in part]
        found += [(line, col, tag) for line, col in sites for tag in tags]

    result = set()
    starts = {}  # ASCII가 아닌 줄만: 줄 번호 -> 글자마다 그 글자가 시작하는 바이트 위치
    for line, col, tag in found:
        if TAG.fullmatch(tag):
            src = lines[line - 1] if line <= len(lines) else ""
            # ast의 열은 UTF-8 바이트 위치다. 태그마다 줄을 다시 인코딩하면 긴 한 줄에서 태그 수 x 줄 길이만큼 걸린다.
            if not src.isascii():
                if line not in starts:
                    starts[line] = list(itertools.accumulate((len(ch.encode()) for ch in src), initial=0))
                col = bisect.bisect_right(starts[line], col) - 1
            result.add((line, col, tag, src))
    return sorted(result)


def _bound(name, scopes):
    """scopes 가운데 name이 묶인 가장 안쪽 범위까지. 묶인 곳이 없으면 빈 튜플(내장 함수이거나 모르는 이름)."""
    # 클래스 범위는 그 본문에서만 보이고 안쪽 함수에서는 보이지 않는다.
    for last in range(len(scopes) - 1, -1, -1):
        bindings, cls = scopes[last]
        if name in bindings and (cls is None or last == len(scopes) - 1):
            return scopes[: last + 1]
    return ()


def _candidates(name, scopes, aliased):
    """name(...)이 부를 수 있는 함수 이름들. 학생이 정의한 것은 빠진다.

    scopes는 name이 묶인 범위까지다. (이 이름에 바로 묶인 것들, 다른 별칭을 한 단계 거친 것들의 묶음 목록)을 돌려준다.
    """
    if not scopes:
        return {name}, []
    direct, shared = set(), []
    for kind, target in scopes[-1][0][name]:  # 어느 대입이 호출 시점에 살아 있는지는 모른다. 후보를 모두 낸다.
        if kind == _CALL:
            direct.add(target)
        elif kind == _NAME:  # f = g. g는 대입한 자리에서 보이는 것이고, 한 단계만 더 본다.
            outer = _bound(target, scopes)
            if not outer:
                direct.add(target)
                continue
            key = id(outer[-1][0]), target
            if key not in aliased:
                # g = x.sort면 sort, g = h처럼 한 번 더 돌아가면 거기서 멈추고 g라고 한다.
                aliased[key] = {t if k == _CALL else target for k, t in outer[-1][0][target] if k in (_CALL, _NAME)}
            shared.append(aliased[key])
    return direct, shared


def _parse(code):
    try:
        # 채점 이미지는 이 바이트를 main.py에 쓰고 `python main.py`로 실행한다. 인터프리터가 파일을 읽는 절차를 그대로 따른다.
        # 다르게 읽으면 `# coding:` 한 줄로 검사기가 보는 프로그램과 실행되는 프로그램을 다르게 만들 수 있다.
        data = code.encode("utf-8", "surrogatepass")
        rows = data.splitlines(keepends=True)  # 인터프리터처럼 \r 하나도 줄 끝으로 본다
        # 선언은 첫 두 줄에서 찾는다. 깨진 바이트(짝 없는 서로게이트)는 주석 안이면 인터프리터를 통과하므로 바꿔 넣고 찾는다.
        first_two = iter([row.decode(errors="replace").encode() for row in rows[:2]])
        encoding, head = tokenize.detect_encoding(first_two.__next__)
        if encoding in ("utf-8", "utf-8-sig"):
            text = data.decode(encoding, "replace")
        else:
            # 선언이 있는 줄까지는 바이트 그대로 읽고, 그 줄의 마지막 바이트부터 선언한 코덱의 텍스트 스트림으로 다시 읽어 첫 줄을 버린다.
            # 통째로 디코딩하면 선언 줄의 글자나 8192바이트 덩어리 경계에 따라 인터프리터와 다른 프로그램이 나온다.
            used = sum(map(len, rows[: len(head)]))
            rest = io.TextIOWrapper(io.BytesIO(data[used - 1 :]), encoding)
            rest.readline()
            text = data[:used].decode(errors="replace") + "".join(rest)
        with warnings.catch_warnings():
            warnings.simplefilter("ignore")  # "\d" 같은 학생 코드의 SyntaxWarning
            return ast.parse(text), _NEWLINE.split(text)
    except (RecursionError, MemoryError) as e:
        # 문법은 맞는데 트리를 만들다 한도에 걸렸다. 인터프리터의 한도는 이보다 몇 단계 깊어서 이런 코드도 실행될 수 있다.
        raise TooDeep(str(e)) from e
    except (ValueError, LookupError) as e:  # 인코딩 오류, NUL
        raise SyntaxError(str(e)) from e
