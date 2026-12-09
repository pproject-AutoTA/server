package com.autota.judge.runner;

import com.autota.judge.Fixtures;
import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.judge.ResultAssembler.Judgement;
import com.autota.judge.message.CaseResult;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeRequest.Testcase;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.Verdict;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class KubernetesRunnerTest {

    private static final String IMAGE = System.getenv().getOrDefault("JUDGE_IMAGE", "autota/judge-image:local");

    private static KubernetesRunner runner(String image, String nodePool, String pullSecret) {
        return new KubernetesRunner(Fixtures.MAPPER, image, Duration.ofSeconds(30), "kubectl", "judge",
                Duration.ofSeconds(60), "500m", "IfNotPresent", pullSecret, nodePool);
    }

    @Test
    void 띄우는_Job이_격리_항목을_건다() {
        Map<String, Object> job = runner(IMAGE, "judge", "ghcr-pull").job("judge-1-abc", Fixtures.request(1), Duration.ofSeconds(35));
        String json = new String(Fixtures.json(job), StandardCharsets.UTF_8);

        // docs/architecture.md §4의 운영 열. 하나라도 빠지면 격리가 뚫린다.
        assertThat(json).contains(
                "\"readOnlyRootFilesystem\":true",
                "\"allowPrivilegeEscalation\":false",
                "\"drop\":[\"ALL\"]",
                "\"runAsNonRoot\":true",
                "\"runAsUser\":10001",
                "\"automountServiceAccountToken\":false",
                "\"enableServiceLinks\":false",
                "\"stdinOnce\":true",
                "\"restartPolicy\":\"Never\"",
                "\"terminationGracePeriodSeconds\":0",
                "\"backoffLimit\":0",
                // 문제 제한 64MB + 여유 256MB. request와 limit이 같다.
                "\"memory\":\"320Mi\"",
                "\"autota/pool\":\"judge\"",
                "\"key\":\"autota/judge\"",
                "\"imagePullSecrets\":[{\"name\":\"ghcr-pull\"}]",
                // 기동 대기 60초 + 실행 상한 35초
                "\"activeDeadlineSeconds\":95");
        assertThat(json).doesNotContain("privileged", "hostNetwork", "hostPID", "shareProcessNamespace");
    }

    @Test
    void 노드_풀과_pull_Secret을_비우면_넣지_않는다() {
        Map<String, Object> job = runner(IMAGE, "", "").job("judge-1-abc", Fixtures.request(1), Duration.ofSeconds(35));
        String json = new String(Fixtures.json(job), StandardCharsets.UTF_8);

        assertThat(json).doesNotContain("nodeSelector", "tolerations", "imagePullSecrets");
    }

    /** kubectl 자리에 스크립트를 넣어 클러스터 없이 실패 경로를 본다. */
    @Nested
    @EnabledOnOs(OS.LINUX)
    class 가짜_kubectl로 {

        @TempDir
        Path dir;

        private KubernetesRunner runnerWith(String script) throws Exception {
            Path kubectl = dir.resolve("kubectl");
            Files.writeString(kubectl, "#!/bin/sh\n" + script);
            Files.setPosixFilePermissions(kubectl, PosixFilePermissions.fromString("rwx------"));
            return new KubernetesRunner(Fixtures.MAPPER, IMAGE, Duration.ofSeconds(30), kubectl.toString(), "judge",
                    Duration.ofSeconds(5), "500m", "IfNotPresent", "", "");
        }

        private static final String RUNNING_POD = """
                {"items":[{"metadata":{"name":"p"},"status":{"phase":"Running",
                 "containerStatuses":[{"state":{"running":{}}}]}}]}""".replace("\n", "");

        @Test
        void attach가_끊기면_컨테이너_결과를_믿지_않고_다시_한다() throws Exception {
            // 요청이 잘린 채 들어가면 컨테이너는 형식 오류(종료 코드 2)로 끝난다. 그대로 믿으면 재시도 없이 FAILED가 된다.
            KubernetesRunner runner = runnerWith("""
                    case "$3" in
                      create|delete) cat > /dev/null; exit 0 ;;
                      get) echo '%s' ;;
                      attach) cat > /dev/null; echo "error: connection lost" >&2; exit 1 ;;
                    esac
                    """.formatted(RUNNING_POD));
            JudgeRequest request = Fixtures.request(1);

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> runner.run(request, Fixtures.json(request)));

            assertThat(e.code()).isEqualTo(ErrorCode.RUNNER_ERROR);
            assertThat(e.retryable()).isTrue();
            assertThat(e.getMessage()).contains("연결이 끊겼다", "connection lost");
        }

        @Test
        void Job을_만들지_못하면_다시_한다() throws Exception {
            KubernetesRunner runner = runnerWith("cat > /dev/null; echo 'forbidden' >&2; exit 1\n");
            JudgeRequest request = Fixtures.request(1);

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> runner.run(request, Fixtures.json(request)));

            assertThat(e.code()).isEqualTo(ErrorCode.RUNNER_ERROR);
            assertThat(e.retryable()).isTrue();
            assertThat(e.getMessage()).contains("forbidden");
        }

        @Test
        void 컨테이너_설정_오류는_기다리지_않고_알린다() throws Exception {
            KubernetesRunner runner = runnerWith("""
                    case "$3" in
                      create|delete) cat > /dev/null; exit 0 ;;
                      get) echo '{"items":[{"metadata":{"name":"p"},"status":{"phase":"Pending","containerStatuses":[{"state":{"waiting":{"reason":"CreateContainerConfigError","message":"secret not found"}}}]}}]}' ;;
                    esac
                    """);
            JudgeRequest request = Fixtures.request(1);

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> runner.run(request, Fixtures.json(request)));

            assertThat(e.code()).isEqualTo(ErrorCode.RUNNER_ERROR);
            assertThat(e.getMessage()).contains("CreateContainerConfigError", "secret not found");
        }

        @Test
        void 뜰_때_채점_레이블의_Job만_지운다() throws Exception {
            Path calls = dir.resolve("calls");
            KubernetesRunner runner = runnerWith("echo \"$@\" >> '%s'\n".formatted(calls));

            runner.afterPropertiesSet();

            // 레이블 없이 지우면 judge 네임스페이스의 다른 Job까지 지운다.
            assertThat(Files.readAllLines(calls)).singleElement().asString()
                    .startsWith("--namespace judge delete jobs -l app=judge ")
                    .contains("--wait=false");
        }

        @Test
        void 남은_Job을_지우지_못해도_워커는_뜬다() throws Exception {
            // Role을 다시 적용하지 않은 클러스터에서는 list가 거부된다. 그래도 채점은 해야 한다.
            KubernetesRunner runner = runnerWith("echo 'forbidden' >&2; exit 1\n");

            runner.afterPropertiesSet();
        }
    }

    /**
     * 실제 클러스터에 Job을 띄운다. JUDGE_K8S_TEST=true일 때만 돈다.
     * 준비: kubectl이 테스트 클러스터를 가리키고, deploy/bootstrap/judge.yaml을 적용했고,
     * 노드에 채점 이미지가 있어야 한다(README.md).
     */
    @Nested
    @EnabledIfEnvironmentVariable(named = "JUDGE_K8S_TEST", matches = "true")
    class 클러스터에서 {

        private final ResultAssembler assembler = new ResultAssembler(Fixtures.MAPPER);

        private Judgement judge(JudgeRequest request) throws RunnerException {
            RunOutput output = runner(IMAGE, "", "").run(request, Fixtures.json(request));
            return assembler.assemble(request, output);
        }

        @Test
        void 케이스별_판정을_받아_제출_판정을_낸다() throws Exception {
            JudgeRequest request = Fixtures.request("a, b = map(int, input().split())\nprint(a + b)\n", 1000, 64, List.of(
                    new Testcase(1, "1 2\n", "3\n"),
                    new Testcase(2, "10 -3\n", "7"),
                    new Testcase(3, "1 1\n", "3\n")));

            Judgement result = judge(request);

            assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.AC, Verdict.AC, Verdict.WA);
            assertThat(result.verdict()).isEqualTo(Verdict.WA);
            assertThat(result.cases().get(2).actualOutput()).isEqualTo("2\n");
            assertThat(result.cases().get(2).memoryKb()).isPositive();
        }

        @Test
        void 한글과_큰_입력도_그대로_넘긴다() throws Exception {
            String big = "가나다 ".repeat(100_000);
            JudgeRequest request = Fixtures.request("import sys\nprint(len(sys.stdin.read().split()))\n", 2000, 128,
                    List.of(new Testcase(1, big, "100000\n")));

            assertThat(judge(request).verdict()).isEqualTo(Verdict.AC);
        }

        @Test
        void 시간_초과와_런타임_오류는_채점_실패가_아니다() throws Exception {
            JudgeRequest request = Fixtures.request("n = int(input())\nwhile n == 1:\n    pass\nraise SystemExit(n)\n", 300, 64, List.of(
                    new Testcase(1, "1\n", ""),
                    new Testcase(2, "2\n", ""),
                    new Testcase(3, "0\n", "")));

            Judgement result = judge(request);

            assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.TLE, Verdict.RE, Verdict.AC);
        }

        @Test
        void 메모리를_넘겨_쓰면_MLE다() throws Exception {
            JudgeRequest request = Fixtures.request("x = bytearray(200 * 1024 * 1024)\nprint(len(x))\n", 2000, 64,
                    List.of(new Testcase(1, "", ""), new Testcase(2, "", "")));

            Judgement result = judge(request);

            assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.MLE, Verdict.MLE);
        }

        @Test
        void 밖으로_접속하지_못하고_루트에_쓰지_못한다() throws Exception {
            // 접속이나 쓰기에 성공하면 그 줄이 출력돼 WA가 된다.
            // 이름 대신 주소로 붙는다. 정책이 패킷을 버리는 클러스터에서는 DNS 조회가 벽시계 상한보다 오래 걸린다.
            // NetworkPolicy는 Pod가 뜬 직후 잠깐 적용되지 않을 수 있어서(kind의 kindnet), 3초 뒤에도 붙을 때만 접속으로 본다.
            String code = """
                    import os, socket, time
                    api = os.environ.get("KUBERNETES_SERVICE_HOST", "10.96.0.1")
                    deadline = time.monotonic() + 3
                    for host, port in (("1.1.1.1", 53), ("8.8.8.8", 53), (api, 443)):
                        while True:
                            try:
                                socket.create_connection((host, port), timeout=1).close()
                            except OSError:
                                break
                            if time.monotonic() > deadline:
                                print("connected", host)
                                break
                            time.sleep(0.2)
                    try:
                        open("/tmp/x", "w").close()
                        print("wrote /tmp")
                    except OSError:
                        pass
                    try:
                        open("/var/run/secrets/kubernetes.io/serviceaccount/token").close()
                        print("token")
                    except OSError:
                        pass
                    print("done")
                    """;
            JudgeRequest request = Fixtures.request(code, 5000, 64, List.of(new Testcase(1, "", "done\n")));

            Judgement result = judge(request);

            assertThat(result.cases().getFirst().actualOutput()).isEqualTo("done\n");
            assertThat(result.verdict()).isEqualTo(Verdict.AC);
        }

        @Test
        void 컨테이너가_요청을_거부하면_재시도하지_않는_실패다() {
            JudgeRequest request = Fixtures.request(1);
            byte[] broken = "{\"code\": 1}".getBytes(StandardCharsets.UTF_8);

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> assembler.assemble(request, runner(IMAGE, "", "").run(request, broken)));

            assertThat(e.retryable()).isFalse();
            assertThat(e.getMessage()).contains("요청 형식 오류");
        }

        @Test
        void 이미지가_없으면_IMAGE_NOT_FOUND다() {
            JudgeRequest request = Fixtures.request(1);

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> runner("autota/no-such-image:none", "", "").run(request, Fixtures.json(request)));

            assertThat(e.code()).isEqualTo(ErrorCode.IMAGE_NOT_FOUND);
            assertThat(e.retryable()).isTrue();
        }

        @Test
        void 갈_노드가_없으면_SCHEDULE_TIMEOUT이다() {
            JudgeRequest request = Fixtures.request(1);
            KubernetesRunner unschedulable = new KubernetesRunner(Fixtures.MAPPER, IMAGE, Duration.ofSeconds(30),
                    "kubectl", "judge", Duration.ofSeconds(5), "500m", "IfNotPresent", "", "no-such-pool");

            RunnerException e = catchThrowableOfType(RunnerException.class,
                    () -> unschedulable.run(request, Fixtures.json(request)));

            assertThat(e.code()).isEqualTo(ErrorCode.SCHEDULE_TIMEOUT);
            assertThat(e.retryable()).isTrue();
        }

        @Test
        void 끝난_Job을_남기지_않는다() throws Exception {
            JudgeRequest request = Fixtures.request("print()", 1000, 64, List.of(new Testcase(1, "", "")));

            judge(request);

            Cli.Captured jobs = Cli.run(List.of("kubectl", "--namespace", "judge", "get", "jobs", "-o", "name"),
                    null, Duration.ofSeconds(30), Cli.SMALL);
            assertThat(jobs.stdout()).doesNotContain("judge-" + request.submissionId() + "-");
        }

        @Test
        void 뜰_때_앞선_워커가_남긴_Job을_지운다() throws Exception {
            // 워커가 요청을 넣기 전에 죽은 경우. 컨테이너는 표준 입력을 기다리며 activeDeadlineSeconds까지 남는다.
            KubernetesRunner runner = runner(IMAGE, "", "");
            String name = "judge-0-leftover";
            byte[] manifest = Fixtures.json(runner.job(name, Fixtures.request(1), Duration.ofSeconds(300)));
            Cli.Captured created = Cli.run(List.of("kubectl", "--namespace", "judge", "create", "-f", "-"),
                    manifest, Duration.ofSeconds(30), Cli.SMALL);
            assertThat(created.exitCode()).as(created.stderr()).isZero();

            runner.afterPropertiesSet();

            Cli.Captured jobs = Cli.run(List.of("kubectl", "--namespace", "judge", "get", "jobs", "-o", "name"),
                    null, Duration.ofSeconds(30), Cli.SMALL);
            assertThat(jobs.stdout()).doesNotContain(name);
        }
    }
}
