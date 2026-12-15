# 허용 요소 검사 워커. 빌드 컨텍스트는 lint-worker/ 다.
#   docker build -t lint-worker lint-worker
# 값은 실행할 때 환경 변수로 준다: RABBITMQ_HOST, RABBITMQ_USERNAME, RABBITMQ_PASSWORD 등(README.md).
# 학생 코드를 파싱만 하고 실행하지 않으므로 채점 이미지 같은 격리 옵션은 필요 없다.
# 채점 이미지(judge-image)와 같은 Python 버전을 쓴다. 버전이 다르면 채점은 되는 문법이 여기서는 SKIPPED가 된다.
FROM python:3.12-slim

# 비특권 사용자. 숫자 UID로 고정해 K8s runAsNonRoot 검사를 통과시킨다.
RUN groupadd --gid 10001 lint \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin lint

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY lint_worker lint_worker

USER 10001:10001

# exec 형식이라 파이썬이 PID 1이 된다. SIGTERM 처리는 worker.py의 run()에 있다.
ENTRYPOINT ["python", "-m", "lint_worker"]
