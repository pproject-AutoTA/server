"""정책 대조 검증. 정책의 모양은 contracts/lint-request.schema.json의 policy와 같다."""

import json
import pathlib
import unittest

from lint_worker.check import check

CONTRACTS = pathlib.Path(__file__).resolve().parents[2] / "contracts"
CLEAN = {"status": "DONE", "flagged": False, "findings": []}
SKIPPED = {"status": "SKIPPED", "flagged": False, "findings": []}
ITERATIVE = "def f(n):\n    r = 1\n    while n:\n        r *= n\n        n -= 1\n    return r\n"
RECURSIVE = "def f(n):\n    return 1 if n < 2 else n * f(n - 1)\n"


def deny(*banned, **rest):
    return {"mode": "DENYLIST", "banned": list(banned), **rest}


def allow(*allowed, **rest):
    return {"mode": "ALLOWLIST", "allowed": list(allowed), **rest}


def found(code, policy):
    return [(f["kind"], f["tag"], f["line"], f["col"]) for f in check(code, policy)["findings"]]


class DenylistTest(unittest.TestCase):
    def test_contract_example(self):
        request = json.loads((CONTRACTS / "examples" / "lint-request.json").read_text("utf-8"))
        example = json.loads((CONTRACTS / "examples" / "lint-result.json").read_text("utf-8"))
        result = check(request["code"], request["policy"])
        self.assertEqual(result, {k: example[k] for k in ("status", "flagged", "findings")})

    def test_code_without_banned_elements_is_clean(self):
        self.assertEqual(check("def solve(arr):\n    return arr\n", deny("call:sorted", "import:heapq")), CLEAN)

    def test_eval_and_getattr_are_banned_without_being_listed(self):
        code = 'x = eval("1")\ny = getattr(x, "real")\n'
        self.assertEqual(found(code, {"mode": "DENYLIST"}), [("BANNED", "call:eval", 1, 4), ("BANNED", "call:getattr", 2, 4)])

    def test_banned_module_covers_its_submodules(self):
        self.assertEqual(found("import os.path\n", deny("import:os")), [("BANNED", "import:os.path", 1, 7)])

    def test_banned_submodule_covers_from_import(self):
        self.assertEqual(found("from os import path\n", deny("import:os.path")), [("BANNED", "import:os.path", 1, 15)])
        self.assertEqual(found("from os import path\n", deny("import:os")), [("BANNED", "import:os.path", 1, 15)])
        self.assertEqual(found("from os import path\n", {"mode": "DENYLIST", "required": ["import:os.path"]}), [])

    def test_banned_submodule_does_not_cover_the_parent_or_lookalikes(self):
        self.assertEqual(found("import os\n", deny("import:os.path")), [])
        self.assertEqual(found("import ossaudiodev\n", deny("import:os")), [])

    def test_allowed_list_is_ignored(self):
        self.assertEqual(check("while True:\n    break\n", deny(allowed=["call:print"])), CLEAN)


class AllowlistTest(unittest.TestCase):
    POLICY = allow("call:print", "call:range", "syntax:For")

    def test_code_inside_the_list_is_clean(self):
        self.assertEqual(check("for i in range(3):\n    print(i)\n", self.POLICY), CLEAN)

    def test_everything_outside_the_list_is_reported_with_its_line(self):
        self.assertEqual(
            check("while True:\n    break\n", self.POLICY),
            {
                "status": "DONE",
                "flagged": True,
                "findings": [
                    {"kind": "NOT_ALLOWED", "tag": "syntax:While", "line": 1, "col": 0, "snippet": "while True:"},
                    {"kind": "NOT_ALLOWED", "tag": "syntax:Break", "line": 2, "col": 4, "snippet": "    break"},
                ],
            },
        )

    def test_call_not_in_the_list_is_reported(self):
        self.assertEqual(found("print(len('a'))\n", self.POLICY), [("NOT_ALLOWED", "call:len", 1, 6)])

    def test_basic_syntax_needs_no_listing(self):
        code = 'def f(a, b=1):\n    if a and -b < 2:\n        return [a][0]\n    return f"{a}"\n'
        self.assertEqual(check(code, allow()), CLEAN)

    def test_helper_nodes_come_with_their_construct(self):
        # 컴프리헨션을 허용하면 그 안의 comprehension 노드, try를 허용하면 except 절을 따로 적지 않아도 된다.
        self.assertEqual(check("x = [i for i in y]\n", allow("syntax:ListComp")), CLEAN)
        self.assertEqual(check("try:\n    pass\nexcept E:\n    pass\n", allow("syntax:Try")), CLEAN)
        self.assertEqual(check("with a as b:\n    pass\n", allow("syntax:With")), CLEAN)
        self.assertEqual(check('print(x, end="")\n', allow("call:print")), CLEAN)
        match = "match x:\n    case [1, y] | {'k': _} if y:\n        pass\n    case C(z=None) | (\"s\" as z):\n        pass\n"
        self.assertEqual(check(match, allow("syntax:Match")), CLEAN)

    def test_eval_stays_banned_even_when_listed(self):
        self.assertEqual(found('eval("1")\n', allow("call:eval")), [("BANNED", "call:eval", 1, 0)])

    def test_banned_list_is_ignored(self):
        self.assertEqual(check("if x:\n    pass\n", allow(banned=["syntax:If"])), CLEAN)

    def test_allowed_module_covers_its_submodules(self):
        self.assertEqual(check("import os.path\n", allow("import:os")), CLEAN)


class RequiredTest(unittest.TestCase):
    MISSING = {"kind": "MISSING_REQUIRED", "tag": "syntax:Recursion", "line": None, "col": None}

    def test_missing_required_element_flags_without_a_position(self):
        self.assertEqual(
            check(ITERATIVE, deny(required=["syntax:Recursion"])),
            {"status": "DONE", "flagged": True, "findings": [self.MISSING]},
        )

    def test_present_required_element_is_clean(self):
        self.assertEqual(check(RECURSIVE, deny(required=["syntax:Recursion"])), CLEAN)

    def test_required_applies_in_allowlist_mode_too(self):
        self.assertEqual(found("x = 1\n", allow(required=["syntax:While"])), [("MISSING_REQUIRED", "syntax:While", None, None)])

    def test_required_element_is_allowed_in_allowlist_mode(self):
        # 필수로 건 요소를 허용 목록에 또 적지 않았다고 NOT_ALLOWED가 되면, 요구를 지킨 제출이 전부 FLAG된다.
        self.assertEqual(check(RECURSIVE, allow("syntax:IfExp", required=["syntax:Recursion"])), CLEAN)
        self.assertEqual(check("import os.path\n", allow(required=["import:os"])), CLEAN)

    def test_repeated_required_tag_is_reported_once(self):
        policy = deny(required=["syntax:For", "syntax:For"])
        self.assertEqual(found("x = 1\n", policy), [("MISSING_REQUIRED", "syntax:For", None, None)])

    def test_required_module_is_satisfied_by_a_submodule(self):
        self.assertEqual(check("import os.path\n", deny(required=["import:os"])), CLEAN)


class LimitsTest(unittest.TestCase):
    def test_unparsable_code_is_skipped_with_no_findings(self):
        policy = deny("call:sorted", required=["syntax:For"])
        self.assertEqual(check("def f(:", policy), SKIPPED)
        self.assertEqual(check("(" * 5000 + ")" * 5000, policy), SKIPPED)

    def test_nesting_too_deep_to_check_is_flagged_instead_of_skipped(self):
        # 문법 오류와 달리 이런 코드는 실행될 수 있다(인터프리터의 한계가 검사기보다 몇 단계 깊다).
        deep = "import os\nx = a" + ".b" * 30000 + "\n"
        too_deep = {"kind": "BANNED", "tag": "syntax:TooDeep", "line": None, "col": None}
        for policy in (deny("import:os", required=["syntax:For"]), allow("syntax:For")):
            with self.subTest(policy["mode"]):
                self.assertEqual(check(deep, policy), {"status": "DONE", "flagged": True, "findings": [too_deep]})

    def test_dotted_name_too_long_to_parse_is_flagged_the_same_way(self):
        too_deep = {"kind": "BANNED", "tag": "syntax:TooDeep", "line": None, "col": None}
        result = check("import os\nimport a" + ".a" * 101 + "\n", deny("import:os"))
        self.assertEqual(result, {"status": "DONE", "flagged": True, "findings": [too_deep]})

    def test_findings_stop_at_100_but_missing_required_survives(self):
        findings = check("sorted(a)\n" * 500, deny("call:sorted", required=["syntax:For"]))["findings"]
        self.assertEqual([f["line"] for f in findings[:-1]], list(range(1, 101)))
        self.assertEqual(findings[-1], {"kind": "MISSING_REQUIRED", "tag": "syntax:For", "line": None, "col": None})

    def test_snippet_is_cut_at_200_characters(self):
        code = "sorted(a)  # " + "가" * 300
        self.assertEqual(check(code, deny("call:sorted"))["findings"][0]["snippet"], "sorted(a)  # " + "가" * 187)

    def test_tag_in_a_finding_is_cut_at_200_characters(self):
        # 이름 길이에는 상한이 없다. 자르지 않으면 6만 자 이름을 100번 부른 제출이 결과 메시지를 6MB로 만든다.
        long = "a" * 60000
        findings = check(f"from m import {long} as f\nf()\nf()\n", allow("import:m"))["findings"]
        self.assertEqual([f["tag"] for f in findings], ["call:" + "a" * 195] * 2)


class PolicyShapeTest(unittest.TestCase):
    def test_policy_that_breaks_the_contract_is_an_error(self):
        # 오타 난 mode를 조용히 DENYLIST로 읽으면 금지가 걸리지 않은 채 "깨끗함"이 나온다.
        for policy in [
            None,
            {},
            {"mode": "ALLOW_LIST"},
            {"mode": "DENYLIST", "banned": "call:sorted"},
            {"mode": "DENYLIST", "banned": [1]},
            {"mode": "DENYLIST", "banned": ["call: sorted"]},
            {"mode": "DENYLIST", "required": ["sorted"]},
            {"mode": "ALLOWLIST", "allowed": [["call:print"]]},
        ]:
            with self.subTest(policy=policy), self.assertRaises(ValueError):
                check("x = 1\n", policy)

    def test_invalid_policy_is_an_error_even_for_unparsable_code(self):
        with self.assertRaises(ValueError):
            check("def f(:", {"mode": "X"})


if __name__ == "__main__":
    unittest.main()
