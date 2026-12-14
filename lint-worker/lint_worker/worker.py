"""lint.queue의 LintRequest를 검사해 LintResult를 result.queue로 보낸다. 소비 규칙은 contracts/README.md."""

import json
import logging
import os
import signal
import ssl
import sys
import threading
import time
import uuid
from datetime import datetime, timezone

import pika
import pika.exceptions

from .check import check

RETRY_SECONDS = 5
CLOSE_SECONDS = 5  # SIGTERM을 받은 뒤 브로커의 닫기 응답을 기다리는 시간
MAX_CODE_LENGTH = 65536  # 계약의 code maxLength(문자 수). 검사 시간이 이 크기를 넘지 않는다는 전제로 잰 것이다.
log = logging.getLogger("lint_worker")


def handle(body):
    """LintRequest 본문을 LintResult로 바꾼다. 읽을 수 없는 메시지면 ValueError. 모르는 필드는 무시한다."""
    try:
        request = json.loads(body)
    except RecursionError as e:  # 수만 겹으로 중첩된 JSON. 다시 받아도 같으므로 읽을 수 없는 메시지다.
        raise ValueError("JSON 중첩이 너무 깊다") from e
    if not isinstance(request, dict):
        raise ValueError("LintRequest가 JSON 객체가 아니다")
    submission_id, code = request.get("submissionId"), request.get("code")
    # bool은 int의 하위 타입이라 type으로 본다.
    if (
        type(submission_id) is not int
        or submission_id < 1
        or not isinstance(code, str)
        or len(code) > MAX_CODE_LENGTH
    ):
        raise ValueError("submissionId 또는 code가 계약(lint-request.schema.json)과 다르다")
    return {
        "submissionId": submission_id,
        **check(code, request.get("policy")),
        "checkedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }


def on_message(channel, method, properties, body):
    tag = method.delivery_tag
    try:
        result = handle(body)
    except ValueError as e:
        # 다시 받아도 같은 결과다. 되돌리지 않으면 브로커가 lint.dlq로 옮긴다.
        log.error("읽을 수 없는 LintRequest를 버린다: %s", e)
        channel.basic_reject(tag, requeue=False)
        return
    except Exception:
        # 검사기의 버그일 수 있다. 되돌리면 delivery-limit(3)을 넘긴 뒤 lint.dlq에 남는다.
        log.exception("검사 중 오류. 메시지를 되돌린다")
        channel.basic_reject(tag, requeue=True)
        return

    try:
        # confirm 모드라 브로커가 받았다고 답할 때까지 기다린다. 큐가 없으면 UnroutableError, 거절하면 NackError.
        # 기다리는 시간에 상한은 두지 않는다. 브로커가 죽으면 heartbeat가 연결을 끊고, 경보로 발행이 막힌 것이면
        # 풀릴 때까지 기다리는 쪽이 낫다. 시한을 두면 그동안의 요청이 재전달 한도를 다 쓰고 lint.dlq로 간다.
        channel.basic_publish(
            "",
            "result.queue",
            json.dumps(result).encode(),
            pika.BasicProperties(
                type="LintResult", content_type="application/json", delivery_mode=2, message_id=str(uuid.uuid4())
            ),
            mandatory=True,
        )
    except (pika.exceptions.UnroutableError, pika.exceptions.NackError) as e:
        log.error("결과를 보내지 못했다. 메시지를 되돌린다: %r", e)
        channel.basic_reject(tag, requeue=True)
        return
    channel.basic_ack(tag)
    log.info(
        "submission %s: %s flagged=%s findings=%d",
        result["submissionId"], result["status"], result["flagged"], len(result["findings"]),
    )


def run():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    # pika는 접속에 실패할 때마다 traceback을 ERROR로 남긴다. 같은 원인을 아래 경고 한 줄로 남기므로 끈다.
    logging.getLogger("pika").setLevel(logging.CRITICAL)
    stopping = False

    def stop(*_):
        nonlocal stopping
        stopping = True
        # 연결을 닫는 인사는 브로커가 답해야 끝난다. 경보로 발행이 막힌 연결에서는 답이 오지 않아 SIGKILL까지 버티게 되므로 시한을 둔다.
        timer = threading.Timer(CLOSE_SECONDS, os._exit, [0])
        timer.daemon = True  # 인사가 제때 끝나면 타이머를 기다리지 않고 끝난다
        timer.start()
        sys.exit(0)

    # 컨테이너에서는 PID 1이라 처리기가 없으면 SIGTERM이 무시되어 종료가 강제 종료 시한까지 늘어진다.
    signal.signal(signal.SIGTERM, stop)
    parameters = _parameters()  # 설정이 틀리면(계정 변수 없음, CA 파일 없음) 재시도하지 않고 여기서 끝난다
    while True:
        try:
            # shortcut: BlockingConnection은 pika 2.0에서 없어진다(1.5가 DeprecationWarning을 낸다), pika를 2.x로 올릴 때 pika.Connection으로 옮긴다
            with pika.BlockingConnection(parameters) as connection:
                channel = connection.channel()
                channel.confirm_delivery()
                channel.basic_qos(prefetch_count=1)
                channel.basic_consume("lint.queue", on_message)
                log.info("lint.queue 소비를 시작한다")
                channel.start_consuming()
                # 예외 없이 돌아왔다면 브로커가 소비를 취소한 것이다(큐가 지워졌을 때 등).
                log.warning("브로커가 소비를 취소했다. %d초 뒤 다시 붙는다", RETRY_SECONDS)
        except Exception as e:
            if stopping:  # 끝내려고 연결을 닫다가 난 오류다. 삼키면 SIGTERM을 받고도 다시 붙어 새 메시지를 받는다.
                raise SystemExit(0) from e
            # AMQPError만 잡으면 안 된다. 접속 단계의 TLS 오류(ssl.SSLError)와 시간 초과는 pika가 감싸지 않고 그대로 올린다.
            # 처리 중이던 메시지는 ack가 없었으므로 브로커가 다시 준다. 네트워크 오류가 아니면 traceback도 남긴다.
            known = isinstance(e, (pika.exceptions.AMQPError, OSError))
            log.warning("브로커와 끊겼다. %d초 뒤 다시 붙는다: %r", RETRY_SECONDS, e, exc_info=not known)
        time.sleep(RETRY_SECONDS)


def _parameters():
    host = os.environ.get("RABBITMQ_HOST", "localhost")
    ca_file = os.environ.get("RABBITMQ_CA_FILE")
    return pika.ConnectionParameters(
        host=host,
        port=int(os.environ.get("RABBITMQ_PORT", "5672")),
        credentials=pika.PlainCredentials(os.environ["RABBITMQ_USERNAME"], os.environ["RABBITMQ_PASSWORD"]),
        # 운영 브로커는 자체 서명 CA로 AMQPS만 받는다. CA 파일을 주면 그 CA로 서버 인증서를 검증한다.
        ssl_options=pika.SSLOptions(ssl.create_default_context(cafile=ca_file), host) if ca_file else None,
    )
