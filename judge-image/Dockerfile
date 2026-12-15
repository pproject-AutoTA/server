# 학생 코드 실행용 채점 이미지. judge-worker가 제출 1건마다 컨테이너 하나를 띄운다.
# 격리 옵션(네트워크 차단, 읽기 전용, 권한 회수, 자원 상한)은 띄우는 쪽이 건다. README.md 참고.
FROM python:3.12-slim

# 비특권 사용자. 숫자 UID로 고정해 K8s runAsNonRoot 검사를 통과시킨다.
RUN groupadd --gid 10001 judge \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin judge \
    && mkdir /work && chown 10001:10001 /work

# pytest 채점(SUB-05)용. 채점 중에는 네트워크가 막혀 있어 미리 깐다.
COPY requirements.txt /opt/judge/
RUN pip install --no-cache-dir --root-user-action=ignore -r /opt/judge/requirements.txt

COPY run.py pytest_case.py /opt/judge/

USER 10001:10001
WORKDIR /work

# -I: 환경 변수와 사용자 site 디렉터리를 무시한다. exec 형식이라 run.py가 PID 1이 된다. run.py의 프로세스 정리(kill -1)가 이를 전제로 한다.
ENTRYPOINT ["python3", "-I", "-B", "/opt/judge/run.py"]
