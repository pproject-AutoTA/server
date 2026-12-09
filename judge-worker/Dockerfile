# judge-worker 실행 이미지. 빌드 컨텍스트는 judge-worker/ 다.
#   docker build -t judge-worker judge-worker
# 값은 실행할 때 환경 변수로 준다: SPRING_RABBITMQ_HOST, SPRING_RABBITMQ_USERNAME,
# SPRING_RABBITMQ_PASSWORD, JUDGE_IMAGE 등(README.md).

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Gradle 배포판·플러그인·의존성 메타데이터 레이어. 빌드 스크립트가 바뀔 때만 다시 받는다.
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN sh ./gradlew --no-daemon dependencies > /dev/null

# 테스트는 워크플로의 빌드 잡에서 돌린다. 여기서는 실행 jar만 만든다.
COPY src/main src/main
RUN sh ./gradlew --no-daemon bootJar && cp build/libs/*.jar app.jar

FROM eclipse-temurin:21-jre
# DockerRunner가 docker CLI로 채점 컨테이너를 띄운다. 데몬은 넣지 않고 호스트 소켓을 마운트해 쓴다.
COPY --from=docker:29-cli /usr/local/bin/docker /usr/local/bin/docker
# KubernetesRunner가 kubectl로 채점 Job을 띄운다. 클러스터 안에서는 Pod의 서비스 계정으로 붙는다.
COPY --from=registry.k8s.io/kubectl:v1.36.0 /bin/kubectl /usr/local/bin/kubectl
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
# 호스트 Docker 소켓을 쓰려면 소켓에 접근할 수 있는 사용자로 띄워야 한다(로컬 compose는 root).
USER 10001
# 헬스 체크(/actuator/health)
EXPOSE 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "app.jar"]
