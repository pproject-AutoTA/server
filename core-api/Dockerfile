# core-api 실행 이미지. 빌드 컨텍스트는 core-api/ 다.
#   docker build -t core-api core-api
# 이미지에는 application.yml(로컬 기본값)만 들어간다. 프로필 파일은 넣지 않는다(.dockerignore).
# 서버 값은 실행할 때 환경 변수로 덮어쓴다. application.yml에 자리표시자가 없으므로
# Spring 표준 이름을 쓴다: SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME,
# SPRING_DATASOURCE_PASSWORD, SPRING_RABBITMQ_HOST 등. JWT_SECRET은 반드시 준다.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Gradle 배포판·플러그인·의존성 메타데이터 레이어. 빌드 스크립트가 바뀔 때만 다시 받는다.
# 의존성 jar 자체는 아래 bootJar 단계에서 받는다.
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN sh ./gradlew --no-daemon dependencies > /dev/null

# 테스트는 워크플로의 빌드 잡에서 돌린다. 여기서는 실행 jar만 만든다.
COPY src/main src/main
RUN sh ./gradlew --no-daemon bootJar && cp build/libs/*.jar app.jar

FROM eclipse-temurin:21-jre
# 교수가 올린 pytest 파일의 구문을 읽는 데만 쓴다(PytestCaseExtractor). 코드를 실행하지는 않는다.
RUN apt-get update \
    && apt-get install -y --no-install-recommends python3-minimal \
    && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER 10001
EXPOSE 8080
# 긴 import 이름 하나로도 Python 파서가 1GB 넘게 쓸 수 있다. 256MB로 묶어 Pod가 함께 죽지 않게 한다.
ENV PYTEST_PYTHONCOMMAND="prlimit,--as=268435456,python3"
# 힙 상한을 컨테이너 메모리 한도의 75%로 잡는다. Pod에 메모리 한도를 반드시 준다.
# 한도가 없으면 노드 메모리 기준이 되고, 1 GiB보다 작게 주면 힙 밖 메모리가 모자라므로 비율을 낮춘다(ADR 0008).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "app.jar"]
