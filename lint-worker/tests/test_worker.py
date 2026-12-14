"""메시지 처리 검증. 브로커 없이 돈다. run()은 가짜 연결로 접속 순서 · 재접속 · SIGTERM 종료만 본다."""

import json
import os
import pathlib
import signal
import ssl
import subprocess
import sys
import tempfile
import unittest
import uuid
from datetime import datetime, timedelta, timezone
from unittest import mock

import jsonschema
import pika
from pika.adapters.utils.connection_workflow import AMQPConnectorStackTimeout

from lint_worker.worker import _parameters, handle, on_message, run

ROOT = pathlib.Path(__file__).resolve().parents[1]
CONTRACTS = ROOT.parent / "contracts"
REQUEST = json.loads((CONTRACTS / "examples" / "lint-request.json").read_text("utf-8"))
RESULT = json.loads((CONTRACTS / "examples" / "lint-result.json").read_text("utf-8"))
RESULT_SCHEMA = json.loads((CONTRACTS / "lint-result.schema.json").read_text("utf-8"))


def body(**changes):
    return json.dumps({**REQUEST, **changes}).encode()


def without_time(result):
    return {k: v for k, v in result.items() if k != "checkedAt"}


class FakeChannel:
    """on_message가 쓰는 BlockingChannel 메서드 셋. 시그니처는 pika 1.5.1과 같고, 호출을 순서대로 적는다."""

    def __init__(self, publish_error=None):
        self.calls = []
        self.publish_error = publish_error

    def basic_publish(self, exchange, routing_key, body, properties=None, mandatory=False):
        self.calls.append(("publish", exchange, routing_key, body, properties, mandatory))
        if self.publish_error:
            raise self.publish_error

    def basic_ack(self, delivery_tag=0, multiple=False):
        self.calls.append(("ack", delivery_tag))

    def basic_reject(self, delivery_tag=0, requeue=True):
        self.calls.append(("reject", delivery_tag, requeue))


def deliver(channel, message):
    on_message(channel, pika.spec.Basic.Deliver(delivery_tag=7), pika.BasicProperties(type="LintRequest"), message)


class HandleTest(unittest.TestCase):
    def test_contract_example(self):
        result = handle(body())
        self.assertEqual(without_time(result), without_time(RESULT))
        self.assertRegex(result["checkedAt"], r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

    def test_checked_at_is_utc_whatever_the_local_time_zone(self):
        class SeoulClock(datetime):  # 시간대가 서울인 기계의 시계
            @classmethod
            def now(cls, tz=None):
                seoul = datetime(2026, 12, 14, 0, 30, tzinfo=timezone(timedelta(hours=9)))
                return seoul.astimezone(tz) if tz else seoul.replace(tzinfo=None)

        with mock.patch("lint_worker.worker.datetime", SeoulClock):
            self.assertEqual(handle(body())["checkedAt"], "2026-12-13T15:30:00Z")

    def test_unknown_fields_are_ignored(self):
        message = body(futureField=1, policy={**REQUEST["policy"], "futureOption": True})
        self.assertEqual(without_time(handle(message)), without_time(RESULT))

    def test_results_match_the_contract_schema(self):
        validator = jsonschema.Draft202012Validator(RESULT_SCHEMA)
        cases = {
            "금지 요소": body(),
            "깨끗함": body(code="x = 1\n"),
            "파싱 불가": body(code="def f(:"),
            "너무 깊은 중첩": body(code="x = a" + ".b" * 30000),
            "필수 요소 없음": body(policy={"mode": "DENYLIST", "required": ["syntax:Recursion"]}),
            "허용 목록 밖": body(policy={"mode": "ALLOWLIST", "allowed": []}),
            "한글 줄": body(code="s = '가나다'; eval(s)\n"),
        }
        for name, message in cases.items():
            with self.subTest(name):
                validator.validate(handle(message))

    def test_code_at_the_contract_limit_is_checked(self):
        self.assertEqual(handle(body(code="#" * 65536))["status"], "DONE")

    def test_unreadable_message_is_a_value_error(self):
        # 다시 받아도 같은 결과라 재시도 없이 버려야 하는 메시지들.
        cases = {
            "JSON 아님": b"not json",
            "UTF-8 아님": b"\xff\xfe",
            "객체 아님": b"[]",
            "JSON 중첩이 너무 깊음": b"[" * 100000,
            "submissionId 없음": json.dumps({k: v for k, v in REQUEST.items() if k != "submissionId"}).encode(),
            "submissionId가 true": body(submissionId=True),
            "submissionId가 문자열": body(submissionId="342"),
            "submissionId가 0": body(submissionId=0),
            "code가 숫자": body(code=1),
            "code가 65536자 초과": body(code="#" * 65537),
            "policy 없음": json.dumps({k: v for k, v in REQUEST.items() if k != "policy"}).encode(),
            "모르는 mode": body(policy={"mode": "X"}),
            "banned가 문자열": body(policy={"mode": "DENYLIST", "banned": "call:sorted"}),
            "banned가 null": body(policy={"mode": "DENYLIST", "banned": None}),  # 스키마는 배열만 받는다. 빈 목록은 []다
            "태그 모양이 아님": body(policy={"mode": "DENYLIST", "banned": ["call: sorted"]}),
        }
        for name, message in cases.items():
            with self.subTest(name), self.assertRaises(ValueError):
                handle(message)


class OnMessageTest(unittest.TestCase):
    def test_result_is_published_then_request_is_acked(self):
        channel = FakeChannel()
        with self.assertLogs("lint_worker", "INFO"):
            deliver(channel, body())
        self.assertEqual([call[0] for call in channel.calls], ["publish", "ack"])
        _, exchange, routing_key, payload, properties, mandatory = channel.calls[0]
        # 기본 exchange에 큐 이름으로 보낸다. mandatory가 빠지면 큐가 없을 때 결과가 조용히 사라진다.
        self.assertEqual((exchange, routing_key, mandatory), ("", "result.queue", True))
        self.assertEqual(without_time(json.loads(payload)), without_time(RESULT))
        self.assertEqual(
            (properties.type, properties.content_type, properties.delivery_mode),
            ("LintResult", "application/json", 2),
        )
        uuid.UUID(properties.message_id)
        self.assertEqual(channel.calls[1], ("ack", 7))

    def test_unreadable_request_is_dropped_without_requeue(self):
        channel = FakeChannel()
        with self.assertLogs("lint_worker", "ERROR"):
            deliver(channel, b"not json")
        self.assertEqual(channel.calls, [("reject", 7, False)])

    def test_checker_failure_puts_the_request_back(self):
        channel = FakeChannel()
        with mock.patch("lint_worker.worker.check", side_effect=RuntimeError("boom")):
            with self.assertLogs("lint_worker", "ERROR"):
                deliver(channel, body())
        self.assertEqual(channel.calls, [("reject", 7, True)])

    def test_unconfirmed_publish_puts_the_request_back(self):
        for error in (pika.exceptions.NackError([]), pika.exceptions.UnroutableError([])):
            with self.subTest(type(error).__name__):
                channel = FakeChannel(publish_error=error)
                with self.assertLogs("lint_worker", "ERROR"):
                    deliver(channel, body())
                self.assertEqual([call[0] for call in channel.calls], ["publish", "reject"])
                self.assertEqual(channel.calls[1], ("reject", 7, True))

    def test_lost_connection_is_left_to_the_reconnect_loop(self):
        # 끊긴 채널에는 reject도 보낼 수 없다. 메시지는 브로커가 다시 준다.
        channel = FakeChannel(publish_error=pika.exceptions.StreamLostError("gone"))
        with self.assertRaises(pika.exceptions.StreamLostError):
            deliver(channel, body())
        self.assertEqual([call[0] for call in channel.calls], ["publish"])


class Stuck(BaseException):
    """가짜 브로커가 테스트를 끝낼 때 낸다. run()의 재접속 루프가 삼키지 못하게 Exception이 아니다."""


class RunTest(unittest.TestCase):
    """가짜 연결로 run()이 브로커에 거는 순서만 본다."""

    ENV = {"RABBITMQ_HOST": "broker", "RABBITMQ_PORT": "5679", "RABBITMQ_USERNAME": "u", "RABBITMQ_PASSWORD": "p"}
    CONNECT = ("connect", "broker", 5679, "u")
    SESSION = [CONNECT, "confirm", ("qos", 1), ("consume", "lint.queue", on_message, False), "close"]

    def setUp(self):
        # run()이 SIGTERM 처리기를 걸지 않아도 테스트 프로세스가 죽지 않게 미리 걸어 두고, 끝나면 되돌린다.
        self.addCleanup(signal.signal, signal.SIGTERM, signal.signal(signal.SIGTERM, lambda *_: None))

    def start(self, *attempts):
        """연결 시도마다 attempts를 하나씩 쓴다. ("connect", 예외)는 접속에서, ("consume", 예외 | signal.SIGTERM)는 소비 중에 난다.
        ("consume", None)은 브로커가 소비를 취소한 경우다.
        셋째 값이 있으면 그 연결은 닫다가 그 예외를 낸다.

        run()을 끝낸 예외, 브로커에 건 호출, 재접속 대기, 로그를 돌려준다.
        """
        events, attempts = [], list(attempts)

        class Channel:
            def __init__(self, outcome):
                self.outcome = outcome

            def confirm_delivery(self):
                events.append("confirm")

            def basic_qos(self, prefetch_size=0, prefetch_count=0, global_qos=False):
                events.append(("qos", prefetch_count))

            def basic_consume(self, queue, on_message_callback, auto_ack=False):
                events.append(("consume", queue, on_message_callback, auto_ack))

            def start_consuming(self):
                if self.outcome is None:  # 브로커가 소비를 취소했다. pika는 예외 없이 돌아온다.
                    return
                if self.outcome is signal.SIGTERM:
                    signal.raise_signal(signal.SIGTERM)  # run()이 건 처리기가 여기서 SystemExit을 낸다
                    raise Stuck("SIGTERM을 받고도 끝나지 않았다")
                raise self.outcome

        class Connection:
            def __init__(self, parameters):
                events.append(("connect", parameters.host, parameters.port, parameters.credentials.username))
                if not attempts:
                    raise Stuck("예상보다 많이 접속한다")
                stage, self.outcome, *self.close_error = attempts.pop(0)
                if stage == "connect":
                    raise self.outcome

            def __enter__(self):
                return self

            def __exit__(self, *exc):
                events.append("close")
                if self.close_error:
                    raise self.close_error[0]

            def channel(self):
                return Channel(self.outcome)

        with (
            mock.patch.dict("os.environ", self.ENV),
            mock.patch("lint_worker.worker.pika.BlockingConnection", Connection),
            mock.patch("lint_worker.worker.time.sleep") as sleep,
            mock.patch("lint_worker.worker.logging.basicConfig"),
            # 진짜 타이머를 두면 SIGTERM을 본 테스트가 끝난 몇 초 뒤에 테스트 프로세스가 통째로 끝난다.
            mock.patch("threading.Timer") as self.close_timer,
            self.assertLogs("lint_worker", "INFO") as logs,
            self.assertRaises(BaseException) as stopped,
        ):
            os.environ.pop("RABBITMQ_CA_FILE", None)  # 개발자 셸에 걸려 있어도 TLS 설정을 타지 않게
            run()
        return stopped.exception, events, sleep.call_args_list, logs.output

    def test_consumes_one_at_a_time_in_confirm_mode_and_reconnects_after_a_lost_connection(self):
        stopped, events, sleeps, _ = self.start(
            ("consume", pika.exceptions.StreamLostError("gone")), ("consume", signal.SIGTERM)
        )
        self.assertIsInstance(stopped, SystemExit)
        self.assertEqual(events, self.SESSION + self.SESSION)
        self.assertEqual(sleeps, [mock.call(5)])

    def test_sigterm_closes_the_connection_and_exits_with_zero(self):
        stopped, events, sleeps, _ = self.start(("consume", signal.SIGTERM))
        self.assertIsInstance(stopped, SystemExit)
        self.assertEqual(stopped.code, 0)
        self.assertEqual(events, self.SESSION)  # 마지막이 "close"다
        self.assertEqual(sleeps, [])

    def test_sigterm_ends_the_worker_even_when_closing_the_connection_fails(self):
        # 닫다가 난 예외가 SystemExit을 대신한다. 재접속 루프가 그것을 삼키면 종료 신호를 받고도 다시 붙어 새 메시지를 받는다.
        stopped, events, sleeps, _ = self.start(("consume", signal.SIGTERM, pika.exceptions.StreamLostError("gone")))
        self.assertIsInstance(stopped, SystemExit)
        self.assertEqual(stopped.code, 0)
        self.assertEqual(events, self.SESSION)
        self.assertEqual(sleeps, [])

    def test_consumer_cancelled_by_the_broker_is_logged_and_reconnects(self):
        # 큐가 지워지면 브로커가 소비를 취소하고 start_consuming()이 그냥 돌아온다. 이유를 남기지 않으면 로그에 "소비를 시작한다"만 되풀이된다.
        stopped, events, sleeps, logs = self.start(("consume", None), ("consume", signal.SIGTERM))
        self.assertIsInstance(stopped, SystemExit)
        self.assertEqual(events, self.SESSION + self.SESSION)
        self.assertEqual(sleeps, [mock.call(5)])
        self.assertEqual([line.split(":")[0] for line in logs], ["INFO", "WARNING", "INFO"])
        self.assertIn("취소", logs[1])

    def test_sigterm_does_not_wait_forever_for_the_broker_to_answer_the_close(self):
        # 경보로 발행이 막힌 연결에서는 닫기 인사에 답이 오지 않는다. 실제 브로커에서 SIGTERM을 받고도 SIGKILL까지 버텼다.
        self.start(("consume", signal.SIGTERM))
        self.close_timer.assert_called_once_with(5, os._exit, [0])
        timer = self.close_timer.return_value
        self.assertIs(timer.daemon, True)  # 인사가 제때 끝나면 타이머를 기다리지 않고 끝나야 한다
        timer.start.assert_called_once_with()

    def test_no_exit_timer_while_the_worker_keeps_running(self):
        self.start(("consume", pika.exceptions.StreamLostError("gone")), ("connect", Stuck("테스트 끝")))
        self.close_timer.assert_not_called()

    def test_retries_when_connecting_fails_outside_amqp(self):
        # TLS 악수 오류(인증서 검증 실패 포함)와 접속 단계 시간 초과는 pika가 AMQPError로 감싸지 않고 그대로 올린다.
        stopped, events, sleeps, logs = self.start(
            ("connect", ssl.SSLCertVerificationError("certificate verify failed")),
            ("connect", AMQPConnectorStackTimeout("handshake timed out")),
            ("consume", signal.SIGTERM),
        )
        self.assertIsInstance(stopped, SystemExit)
        self.assertEqual(events, [self.CONNECT, self.CONNECT] + self.SESSION)
        self.assertEqual(sleeps, [mock.call(5), mock.call(5)])
        self.assertIn("certificate verify failed", logs[0])  # 원인이 로그에 남아야 설정 오류를 알아챈다

    def test_bad_settings_end_the_worker_instead_of_retrying(self):
        cases = {
            "계정 변수 없음": ({"RABBITMQ_PASSWORD": "p"}, KeyError),
            "CA 파일 없음": ({**self.ENV, "RABBITMQ_CA_FILE": str(ROOT / "no-such-ca.pem")}, FileNotFoundError),
        }
        for name, (env, error) in cases.items():
            with (
                self.subTest(name),
                mock.patch.dict("os.environ", env, clear=True),
                mock.patch("lint_worker.worker.pika.BlockingConnection") as connect,
                mock.patch("lint_worker.worker.time.sleep", side_effect=Stuck("설정 오류인데 재시도한다")),
                mock.patch("lint_worker.worker.logging.basicConfig"),
                self.assertRaises(error),
            ):
                run()
            connect.assert_not_called()


class ParametersTest(unittest.TestCase):
    def test_ca_file_turns_on_tls_that_verifies_the_broker_certificate_and_host(self):
        # 검증을 끈 컨텍스트나 호스트 이름이 빠진 설정으로도 접속은 된다. 그래서 여기서 못 박는다.
        context = ssl.create_default_context()
        env = {**RunTest.ENV, "RABBITMQ_CA_FILE": "ca.pem"}
        with (
            mock.patch.dict("os.environ", env),
            mock.patch("lint_worker.worker.ssl.create_default_context", return_value=context) as create,
        ):
            options = _parameters().ssl_options
        create.assert_called_once_with(cafile="ca.pem")
        self.assertIs(options.context, context)
        self.assertEqual(options.server_hostname, "broker")
        self.assertEqual((context.verify_mode, context.check_hostname), (ssl.CERT_REQUIRED, True))

    def test_port_defaults_to_plain_amqp_even_with_a_ca_file(self):
        # CA 파일을 줘도 포트는 따라 바뀌지 않는다. 운영(AMQPS 5671)은 포트를 함께 준다.
        context = ssl.create_default_context()
        env = {**RunTest.ENV, "RABBITMQ_CA_FILE": "ca.pem"}
        with (
            mock.patch.dict("os.environ", env),
            mock.patch("lint_worker.worker.ssl.create_default_context", return_value=context),
        ):
            del os.environ["RABBITMQ_PORT"]
            self.assertEqual(_parameters().port, 5672)

    def test_without_a_ca_file_the_connection_is_plain(self):
        with mock.patch.dict("os.environ", RunTest.ENV):
            os.environ.pop("RABBITMQ_CA_FILE", None)
            self.assertIsNone(_parameters().ssl_options)


class CommandTest(unittest.TestCase):
    def test_check_command_prints_the_result_as_json(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = pathlib.Path(tmp, "main.py")
            policy = pathlib.Path(tmp, "policy.json")
            code.write_text(REQUEST["code"], "utf-8")
            policy.write_text(json.dumps(REQUEST["policy"]), "utf-8")
            done = subprocess.run(
                [sys.executable, "-m", "lint_worker", "check", str(code), "--policy", str(policy)],
                cwd=ROOT, capture_output=True, text=True,
            )
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(json.loads(done.stdout), without_time(without_id(RESULT)))

    def test_check_command_without_policy_only_applies_the_always_banned_calls(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = pathlib.Path(tmp, "main.py")
            code.write_text("x = sorted([2, 1])\ny = eval('1')\n", "utf-8")
            done = subprocess.run(
                [sys.executable, "-m", "lint_worker", "check", str(code)], cwd=ROOT, capture_output=True, text=True
            )
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual([f["tag"] for f in json.loads(done.stdout)["findings"]], ["call:eval"])


def without_id(result):
    return {k: v for k, v in result.items() if k != "submissionId"}


if __name__ == "__main__":
    unittest.main()
