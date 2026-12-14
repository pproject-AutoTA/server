"""태그 추출 검증. 기대값은 기획서 7절의 규칙과 CPython 3.12가 주는 위치를 손으로 맞춘 것이다.

    cd lint-worker
    python -m unittest discover -s tests -v
"""

import ast
import os
import re
import subprocess
import sys
import tempfile
import time
import unittest
import warnings

from lint_worker.extract import TooDeep, extract

CONTRACT_TAG = re.compile(r"^(import|call|syntax):[A-Za-z_][A-Za-z0-9_.]*$")


def tags(code):
    return {tag for _, _, tag, _ in extract(code)}


def calls(code):
    return {tag for tag in tags(code) if tag.startswith("call:")}


def imports(code):
    return {tag for tag in tags(code) if tag.startswith("import:")}


def at(code, tag):
    return [(line, col) for line, col, found, _ in extract(code) if found == tag]


def call_sites(code):
    return [(line, col) for line, col, tag, _ in extract(code) if tag.startswith("call:")]


def runs(code):
    """채점 이미지처럼 코드를 main.py에 바이트로 쓰고 실행한 표준 출력."""
    with tempfile.TemporaryDirectory() as folder:
        with open(os.path.join(folder, "main.py"), "wb") as f:
            f.write(code.encode("utf-8", "surrogatepass"))
        done = subprocess.run([sys.executable, "-I", "-B", "main.py"], cwd=folder, capture_output=True, timeout=60)
    return done.stdout.decode().strip()


def seen_imports(code):
    try:
        return imports(code)
    except SyntaxError:
        return "파싱 실패"


class ImportTest(unittest.TestCase):
    def test_import_keeps_the_full_module_name(self):
        self.assertEqual(imports("import heapq\nimport a.b as c\n"), {"import:heapq", "import:a.b"})

    def test_from_import_tags_each_name_as_a_submodule(self):
        # from os import path는 os.path를 들여올 수 있다. 접두 일치라 import:os 금지에도 그대로 걸린다.
        self.assertEqual(imports("from os import path, sep\n"), {"import:os.path", "import:os.sep"})
        self.assertEqual(imports("from xml.etree import ElementTree as ET\n"), {"import:xml.etree.ElementTree"})

    def test_from_import_falls_back_to_the_module_when_the_name_is_not_a_tag(self):
        self.assertEqual(imports("from os import *\n"), {"import:os"})

    def test_relative_import_without_module_has_no_tag(self):
        self.assertEqual(imports("from . import x\n"), set())


class SyntaxTest(unittest.TestCase):
    def test_every_node_kind_is_tagged(self):
        self.assertLessEqual({"syntax:ListComp", "syntax:comprehension"}, tags("x = [i for i in y]"))
        self.assertLessEqual({"syntax:BinOp", "syntax:Pow"}, tags("a ** b"))
        self.assertIn("syntax:In", tags("x in y"))

    def test_load_store_contexts_are_not_tags(self):
        self.assertEqual(tags("x = y") & {"syntax:Load", "syntax:Store", "syntax:Del"}, set())

    def test_comments_and_strings_are_not_code(self):
        # 기획서 7절 규칙 1. 문자열 검색으로 바꾸면 깨진다.
        code = "# sorted(a)\ns = 'import os; eval(x)'\n"
        self.assertEqual(calls(code) | imports(code), set())


class CallTest(unittest.TestCase):
    def test_function_and_method_names(self):
        self.assertEqual(calls("sorted(a)"), {"call:sorted"})
        self.assertEqual(calls("a.sort()"), {"call:sort"})
        self.assertEqual(calls("os.path.join(a)"), {"call:join"})

    def test_decorator_is_a_call(self):
        # @f 아래의 def g는 g = f(g)다. 호출 노드가 없다고 빼면 @eval 한 줄로 항상 금지를 피한다.
        self.assertEqual(at("@eval\n@lambda f: '1+1'\ndef y(): pass\n", "call:eval"), [(1, 1)])
        self.assertEqual(at("@a.b.wrap\nclass C: pass\n", "call:wrap"), [(1, 5)])
        self.assertEqual(calls("class A:\n    @staticmethod\n    def f(): pass\n"), {"call:staticmethod"})
        # 괄호가 있으면 이미 호출이다. 그 결과를 다시 부르는 것은 이름이 없어 태그가 없다.
        self.assertEqual(calls("@functools.lru_cache(maxsize=None)\ndef f(n): return n\n"), {"call:lru_cache"})

    def test_decorator_name_is_resolved_like_any_other_call(self):
        self.assertEqual(calls("def deco(f):\n    return f\n@deco\ndef g(): pass\n"), set())
        self.assertEqual(calls("from functools import cache as c\n@c\ndef f(): pass\n"), {"call:cache"})
        # 데코레이터는 정의 밖에서 계산된다. 본문의 지역 이름이 닿지 않는다.
        self.assertEqual(calls("@sorted\ndef f():\n    sorted = len\n"), {"call:sorted"})

    def test_other_call_shapes_have_no_call_tag(self):
        self.assertEqual(calls("fs[0](1)"), set())
        self.assertEqual(calls("(lambda x: x)(1)"), set())

    def test_from_import_alias_resolves_to_the_original_name(self):
        self.assertEqual(calls("from math import sqrt as s\ns(4)\n"), {"call:sqrt"})
        self.assertEqual(calls("from math import sqrt\nsqrt(4)\n"), {"call:sqrt"})

    def test_simple_assignment_is_followed_one_step(self):
        self.assertEqual(calls("f = sorted\nf(a)\n"), {"call:sorted"})
        self.assertEqual(calls("import sys\ninput = sys.stdin.readline\nn = input()\n"), {"call:readline"})
        self.assertEqual(calls("f: object = sorted\nf(a)\n"), {"call:sorted"})
        self.assertEqual(calls("f = g = sorted\ng(a)\n"), {"call:sorted"})

    def test_assignment_is_not_followed_a_second_step(self):
        self.assertEqual(calls("f = sorted\ng = f\ng(a)\n"), {"call:f"})

    def test_assignment_to_an_import_alias_resolves_through_the_import(self):
        self.assertEqual(calls("from heapq import heappush as hp\npush = hp\npush(h, 1)\n"), {"call:heappush"})

    def test_reassigned_alias_reports_every_candidate(self):
        # 어느 대입이 호출 시점에 살아 있는지 모른다. 하나만 고르면 f = len 한 줄로 sorted를 숨길 수 있다.
        self.assertEqual(calls("f = len\nf = sorted\nf(a)\n"), {"call:len", "call:sorted"})


class ManyCandidatesTest(unittest.TestCase):
    """후보 수 x 호출 수만큼 태그를 내면 3KB짜리 제출 하나가 태그 8만 건을 만든다. 64KB면 수천만 건이다."""

    def test_more_than_sixteen_candidates_are_reported_once_at_the_first_call(self):
        many = range(200)
        cases = {  # 이름: (코드, 첫 호출 자리)
            "한 이름에 대입 200번, 호출 400번": ("".join(f"f = a{i}\n" for i in many) + "f()\n" * 400, (201, 0)),
            "호출마다 다른 함수 안": (
                "".join(f"f = a{i}\n" for i in many) + "".join(f"def g{i}():\n    f()\n" for i in range(400)),
                (202, 4),
            ),
            "후보가 많은 이름을 가리키는 별칭 400개": (
                "".join(f"g = x.a{i}\n" for i in many) + "".join(f"f{i} = g\nf{i}()\n" for i in range(400)),
                (202, 0),
            ),
            "후보가 하나씩인 별칭 200개를 거침": (
                "".join(f"g{i} = x.a{i}\nf = g{i}\n" for i in many) + "f()\n" * 400,
                (401, 0),
            ),
        }
        for name, (code, first) in cases.items():
            with self.subTest(name):
                # 후보는 하나도 빠지면 안 된다. 빠지면 대입을 17번 해서 금지 함수를 숨길 수 있다.
                self.assertEqual(calls(code), {f"call:a{i}" for i in many})
                self.assertEqual(set(call_sites(code)), {first})

    def test_up_to_sixteen_candidates_are_reported_at_every_call(self):
        sixteen = "".join(f"f = a{i}\n" for i in range(16)) + "f()\nf()\n"
        self.assertEqual(len(call_sites(sixteen)), 32)
        seventeen = "".join(f"f = a{i}\n" for i in range(17)) + "f()\nf()\n"
        self.assertEqual(len(call_sites(seventeen)), 17)


class UserDefinedTest(unittest.TestCase):
    def test_calls_to_names_the_student_defined_are_dropped(self):
        self.assertEqual(calls("def solve(a):\n    return a\nsolve(1)\n"), set())
        self.assertEqual(calls("class Node:\n    pass\nNode()\n"), set())
        self.assertEqual(calls("sq = lambda x: x * x\nsq(2)\n"), set())

    def test_definition_after_the_call_site_still_counts(self):
        self.assertEqual(calls("def main():\n    helper()\ndef helper():\n    pass\n"), set())

    def test_alias_of_a_student_function_is_dropped(self):
        self.assertEqual(calls("def solve(a):\n    return a\ng = solve\ng(1)\n"), set())

    def test_method_name_does_not_hide_a_builtin_of_the_same_name(self):
        # 메서드는 이름만으로 부를 수 없다. sum(a)는 내장 함수다.
        self.assertEqual(calls("class C:\n    def sum(self, a):\n        return sum(a)\n"), {"call:sum"})

    def test_method_calls_are_never_dropped(self):
        # 기획서 7절의 한계: 메서드의 타입을 모르므로 학생이 만든 클래스의 .sort()도 남는다.
        self.assertEqual(calls("class C:\n    def sort(self):\n        pass\nx = C()\nx.sort()\n"), {"call:sort"})


    def test_student_definitions_do_not_hide_always_banned_calls(self):
        # 실행되지 않는 정의 두 줄로 항상 금지가 풀리면 안 된다.
        self.assertEqual(calls("if 0:\n    def eval(x): pass\nprint(eval('1'))\n"), {"call:print", "call:eval"})
        self.assertEqual(calls("class getattr: pass\ngetattr(1, 'real')\n"), {"call:getattr"})
        self.assertEqual(calls("def eval(): pass\ne = eval\ne()\n"), {"call:eval"})


class ScopeTest(unittest.TestCase):
    """대입과 정의는 그것이 보이는 범위 안의 호출에만 적용한다."""

    def test_local_variable_named_like_a_builtin_does_not_hide_the_builtin_elsewhere(self):
        # "max 없이 최댓값 구하기"에서 흔한 모양. 지역 변수 max 때문에 바깥의 max() 호출을 놓치면 안 된다.
        code = "def find_max(a, b):\n    max = a\n    if b > max:\n        max = b\n    return max\nprint(max(1, 2))\n"
        self.assertEqual(calls(code), {"call:print", "call:max"})
        code = "def f(node):\n    len = node.size\n    return len\nprint(len('abc'))\n"
        self.assertEqual(calls(code), {"call:print", "call:len"})

    def test_local_alias_applies_only_inside_its_function(self):
        code = "def f(a):\n    s = sorted\n    return s(a)\ndef g(a):\n    return s(a)\n"
        self.assertEqual(at(code, "call:sorted"), [(3, 11)])
        self.assertEqual(at(code, "call:s"), [(5, 11)])

    def test_nested_function_sees_the_alias_of_its_enclosing_function(self):
        code = "def outer(a):\n    s = sorted\n    def inner():\n        return s(a)\n    return inner()\n"
        self.assertEqual(calls(code), {"call:sorted"})

    def test_module_level_alias_applies_inside_functions(self):
        code = "import sys\ninput = sys.stdin.readline\ndef main():\n    return input()\n"
        self.assertEqual(calls(code), {"call:readline"})

    def test_nested_definition_does_not_hide_the_builtin_outside_its_function(self):
        code = "def helper():\n    def sorted(x):\n        return x\n    return sorted([1])\nprint(sorted([2, 1]))\n"
        self.assertEqual(at(code, "call:sorted"), [(5, 6)])

    def test_defaults_and_base_classes_are_resolved_outside_the_definition(self):
        # 기본값 · 데코레이터 · 부모 클래스는 정의 밖에서 계산된다. 본문의 지역 이름이 거기까지 닿으면 안 된다.
        code = "def g(xs, n=len(xs)):\n    len = xs.count\n    return len(n)\n"
        self.assertEqual(at(code, "call:len"), [(1, 12)])
        self.assertEqual(at(code, "call:count"), [(3, 11)])
        code = "def base():\n    return object\nclass A(base()):\n    base = sorted\n"
        self.assertEqual(calls(code), set())

    def test_class_body_can_call_a_function_defined_in_the_same_class(self):
        self.assertEqual(calls("class A:\n    def f(x):\n        return x\n    y = f(1)\n"), set())


class RecursionTest(unittest.TestCase):
    def test_function_calling_itself(self):
        code = "def f(n):\n    return f(n - 1)\n"
        self.assertEqual(at(code, "syntax:Recursion"), [(2, 11)])
        self.assertEqual(calls(code), set())

    def test_method_calling_itself_through_self(self):
        code = "class S:\n    def dfs(self, v):\n        self.dfs(v)\n"
        self.assertEqual(at(code, "syntax:Recursion"), [(3, 13)])
        self.assertEqual(calls(code), {"call:dfs"})
        # 위치 전용으로 받은 self도 받는 쪽이다.
        code = "class S:\n    def dfs(self, /, v):\n        self.dfs(v)\n"
        self.assertEqual(at(code, "syntax:Recursion"), [(3, 13)])

    def test_static_method_calling_itself_through_the_class(self):
        code = "class S:\n    @staticmethod\n    def fib(n):\n        return S.fib(n - 1)\n"
        self.assertEqual(at(code, "syntax:Recursion"), [(4, 17)])

    def test_only_the_call_inside_the_function_is_recursion(self):
        code = "def solve():\n    def dfs(v):\n        dfs(v)\n    dfs(0)\n"
        self.assertEqual(at(code, "syntax:Recursion"), [(3, 8)])

    def test_same_name_on_another_object_is_not_recursion(self):
        self.assertNotIn("syntax:Recursion", tags("class S:\n    def sort(self):\n        self.items.sort()\n"))
        self.assertNotIn("syntax:Recursion", tags("class S:\n    def sort(self, other):\n        other.sort()\n"))

    def test_bare_call_inside_a_method_is_not_recursion(self):
        # 메서드 dfs 안의 dfs(v)는 전역 함수 dfs를 부른다.
        self.assertNotIn("syntax:Recursion", tags("class S:\n    def dfs(self, v):\n        dfs(v)\n"))

    def test_call_in_a_default_argument_is_not_recursion(self):
        # 기본값의 f(1)은 함수가 만들어지기 전에 계산된다. 앞서 정의한 f를 부르는 것이다.
        code = "def f(n):\n    return n\ndef f(n, k=f(1)):\n    return k\n"
        self.assertNotIn("syntax:Recursion", tags(code))

    def test_plain_call_is_not_recursion(self):
        self.assertNotIn("syntax:Recursion", tags("def f():\n    pass\nf()\n"))


class PositionTest(unittest.TestCase):
    def test_contract_example(self):
        found = [t for t in extract("def solve(arr):\n    return sorted(arr)\n") if t[2] == "call:sorted"]
        self.assertEqual(found, [(2, 11, "call:sorted", "    return sorted(arr)")])

    def test_column_counts_characters_not_utf8_bytes(self):
        self.assertEqual(at("s = '가나다'; sorted(s)", "call:sorted"), [(1, 11)])

    def test_method_call_points_at_the_line_of_the_method_name(self):
        self.assertEqual(at("(data\n  .sort())", "call:sort"), [(2, 3)])

    def test_lines_split_only_where_python_splits_them(self):
        for code, want in [
            ("a=1\rb=sorted(a)", (2, 2, "call:sorted", "b=sorted(a)")),
            ("a=1\r\nb=sorted(a)", (2, 2, "call:sorted", "b=sorted(a)")),
            ("x='\x0c\u2028'\nsorted(x)", (2, 0, "call:sorted", "sorted(x)")),
        ]:
            with self.subTest(code=code):
                self.assertIn(want, extract(code))

    def test_each_imported_module_has_its_own_position(self):
        self.assertEqual(at("import a, b", "import:b"), [(1, 10)])

    def test_node_without_position_uses_its_parent(self):
        self.assertEqual(at("x = a ** b", "syntax:Pow"), [(1, 4)])
        self.assertEqual(extract(""), [(1, 0, "syntax:Module", "")])

    def test_same_tag_at_the_same_position_appears_once(self):
        # a + b + c의 두 BinOp은 같은 자리에서 시작한다.
        self.assertEqual(at("a + b + c", "syntax:Add"), [(1, 0)])

    def test_result_is_in_source_order(self):
        found = [tag for _, _, tag, _ in extract("import os\nx = eval('1')\n")]
        self.assertLess(found.index("import:os"), found.index("call:eval"))


class SourceEncodingTest(unittest.TestCase):
    """채점 이미지는 코드를 main.py에 써서 실행한다. BOM과 coding 선언이 거기서 적용되므로 검사기도 같게 읽어야 한다."""

    def test_sees_the_program_the_interpreter_actually_runs(self):
        # 검사기는 못 읽거나 다르게 읽는데 인터프리터는 실행하면, 머리말 한 줄로 무엇이든 숨길 수 있다.
        # 기준은 ast.parse(바이트)가 아니라 파일 실행이다. 둘은 선언 줄을 다르게 다룬다.
        cases = {
            "선언 줄에 한글": "# coding: ascii 한글\nimport os\nprint('RAN')\n",
            "선언 줄 끝의 역슬래시": "# coding: unicode_escape \\\nimport os\nprint('RAN')\n",
            "CR만으로 끝나는 줄": "\r# coding: utf-7\r+AGkAbQBwAG8AcgB0- os\rprint('RAN')\r",
            # 인터프리터는 선언 뒤를 8192바이트씩 따로 디코딩한다. punycode는 덩어리마다 결과가 달라진다.
            "8192바이트 경계를 두 번 넘는 punycode": (
                "# coding: punycode\n#" + "x" * 8188 + "\n-#" + "y" * 8189 + "\n-import os\nprint('RAN')\n#-"
            ),
            "선언 줄의 짝 없는 서로게이트": "# coding: utf-8 \ud800\nimport os\nprint('RAN')\n",
            "BOM 뒤 주석의 짝 없는 서로게이트": "\ufeff# \ud800\nimport os\nprint('RAN')\n",
            # locale은 코덱 이름이 아니라 "로캘 인코딩으로 읽어라"는 io.open의 특별한 값이라 인터프리터가 받는다.
            "코덱이 아닌 이름 locale": "# coding: locale\nimport os\nprint('RAN')\n",
        }
        for name, code in cases.items():
            with self.subTest(name):
                self.assertEqual(runs(code), "RAN", "인터프리터가 실행하지 않는 입력이면 이 사례는 뜻이 없다")
                self.assertEqual(seen_imports(code), {"import:os"})

    def test_locale_declaration_is_read_as_utf8_like_the_judge(self):
        # 채점 이미지는 UTF-8 모드로 실행하므로 로캘 인코딩이 UTF-8이다. 검사기를 돌리는 기계의 로캘(윈도우는 cp949)을 따르면 안 된다.
        self.assertEqual(at("# coding: locale\ns = '가나다'; sorted(s)\n", "call:sorted"), [(2, 11)])

    def test_bom_is_not_a_syntax_error(self):
        self.assertEqual(imports("\ufeffimport os\n"), {"import:os"})

    def test_code_hidden_behind_a_coding_declaration_is_seen(self):
        self.assertIn((2, 7, "import:os", "import os"), extract("# coding: utf-7\n+AGkAbQBwAG8AcgB0- os\n"))
        self.assertEqual(imports("# coding: unicode_escape\nx = 1 #\\nimport os\n"), {"import:os"})

    def test_undecodable_source_is_a_syntax_error(self):
        for code in [
            "# coding: nope\nx = 1\n",
            "# coding: ascii\nx = '가'\n",
            "# coding: rot13\nx = 1\n",
            "# coding: locale\nx = 1  # \ud800\n",  # 선언한 코덱으로 읽을 때는 주석 안의 깨진 바이트도 오류다
        ]:
            with self.subTest(code=code), self.assertRaises(SyntaxError):
                extract(code)


class RobustnessTest(unittest.TestCase):
    def test_unparsable_code_is_a_syntax_error(self):
        cases = {
            "문법 오류": "def f(:",
            "NUL": "\x00",
            "코드 자리의 짝 없는 서로게이트": "x\ud800 = 1",
            "4300자리 넘는 정수": "x = " + "9" * 5000,
            "괄호 5000겹": "(" * 5000 + ")" * 5000,
        }
        for name, code in cases.items():
            with self.subTest(name), self.assertRaises(SyntaxError):
                extract(code)

    def test_nesting_too_deep_to_build_a_tree_is_not_a_syntax_error(self):
        cases = {
            "파서 스택 초과": "-" * 100000 + "1",
            "구문 트리 깊이 초과": "x = " + "1+" * 100000 + "1",
        }
        for name, code in cases.items():
            with self.subTest(name), self.assertRaises(TooDeep):
                extract(code)

    def test_long_dotted_name_is_too_deep_without_being_parsed(self):
        # CPython 파서는 점으로 이은 import 이름에 마디를 붙일 때마다 문자열을 새로 만들어 쌓아 둔다.
        # 65536자짜리 import a.a.a… 하나가 수십 초와 수 GB를 쓰므로, 점이 100개를 넘는 이름은 파서에 넘기지 않는다.
        cases = {
            "import": "import a" + ".a" * 101,
            "from": "from a" + ".a" * 101 + " import b",
            "공백과 줄 잇기를 섞음": "import a" + " . \\\n\ta" * 101,
            "CRLF 줄 잇기": "import a" + "\\\r\n.a" * 101,
            "CR 줄 잇기": "import a" + "\\\r.a" * 101,
            "마디 사이 폼피드": "import a" + ".\fa\f" * 101,
            "결합 문자가 든 이름": "import a" + ".a\u0301" * 101,
            "BMP 밖의 글자로 된 이름": "import a" + ".\U00020000" * 101,
            "다른 문장 뒤": "if x: pass; import a" + ".a" * 101,
            # 문법 오류여도 파서는 이름을 다 이어 붙인 뒤에야 오류를 안다.
            "문법 오류로 끝남": "import a" + ".a" * 101 + ".",
            "import가 빠진 from": "from a" + ".a" * 101,
        }
        for name, code in cases.items():
            with self.subTest(name), self.assertRaises(TooDeep):
                extract(code)

    def test_ordinary_dots_are_not_a_long_dotted_name(self):
        self.assertEqual(imports("import a" + ".a" * 100), {"import:a" + ".a" * 100})
        cases = {
            "import가 아닌 속성 사슬": "x = a" + ".b" * 500,
            "메서드 호출 사슬": "x" + ".a()" * 500,
            "실수 목록": "x = [" + "0.5, " * 2000 + "]",
            "import 여러 줄": "import os.path\n" * 500,
            "마침표가 많은 주석과 문자열": "import os  # 뒤는 설명\n# " + "한다. " * 500 + "\ns = '" + "끝. " * 500 + "'",
        }
        for name, code in cases.items():
            with self.subTest(name):
                self.assertIn("syntax:Module", tags(code))

    def test_interpreter_runs_code_nested_deeper_than_the_checker_can_build(self):
        # TooDeep을 문법 오류(실행되지 않는 코드)로 치면 안 되는 이유. 깊게 중첩한 식 하나로 검사를 통째로 피할 수 있다.
        def code(depth):
            return "def _():\n return a" + "[0]" * depth + "\nimport os\nprint('RAN')\n"

        built, refused = 0, 30000  # ast.parse가 built겹은 만들고 refused겹은 포기한다
        while refused - built > 1:
            middle = (built + refused) // 2
            try:
                ast.parse(code(middle))
                built = middle
            except RecursionError:
                refused = middle
        self.assertEqual(runs(code(refused)), "RAN")
        with self.assertRaises(TooDeep):
            extract(code(refused))

    def test_deep_but_valid_expression_does_not_hit_the_recursion_limit(self):
        # 깊이 2000. 파이썬 재귀 한도(1000)를 넘지만 파싱은 된다.
        self.assertIn("syntax:Add", tags("x = " + "1+" * 2000 + "1"))

    def test_largest_submission_is_checked_within_seconds(self):
        # 워커는 한 번에 한 건만 처리하고 검사하는 동안 heartbeat를 보내지 못한다. 한 건이 오래 걸리면 모두가 밀린다.
        cases = {
            "한글이 섞인 65535자 한 줄": "-가;" * 21845,
            "후보 2000개 x 호출 4000번": "def _():\n " + "".join(f"f=a{i:x};" for i in range(2000)) + "f();" * 4000 + "\n",
        }
        for name, code in cases.items():
            with self.subTest(name):
                self.assertLessEqual(len(code), 65536)
                started = time.process_time()
                extract(code)
                self.assertLess(time.process_time() - started, 5)

    def test_warnings_from_student_code_are_swallowed(self):
        with warnings.catch_warnings():
            warnings.simplefilter("error")
            self.assertIn("syntax:Constant", tags('x = "\\d"'))


class TagShapeTest(unittest.TestCase):
    def test_non_ascii_names_are_not_tags(self):
        # 계약의 태그 정규식은 ASCII만 받는다. 내장 · 표준 라이브러리 이름은 모두 ASCII다.
        code = "import 모듈\ndef 합(a):\n    return a\nx.추가(1)\n합(1)\n없는함수(2)\n"
        self.assertEqual(calls(code) | imports(code), set())
        for tag in tags(code):
            self.assertRegex(tag, CONTRACT_TAG)

    def test_fullwidth_spelling_of_a_builtin_is_normalized(self):
        # 파서가 식별자를 NFKC로 정규화한다. 이 가정이 깨지면 ｅｖａｌ로 금지를 피할 수 있다.
        self.assertEqual(calls("ｅｖａｌ('1')"), {"call:eval"})


if __name__ == "__main__":
    unittest.main()
