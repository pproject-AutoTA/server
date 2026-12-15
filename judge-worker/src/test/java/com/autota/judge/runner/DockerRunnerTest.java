package com.autota.judge.runner;

import com.autota.judge.Fixtures;
import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.judge.ResultAssembler.Judgement;
import com.autota.judge.message.CaseResult;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeRequest.Testcase;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * 실제 채점 이미지를 띄운다. Docker와 이미지가 있을 때만 돈다.
 *   docker build -t autota/judge-image:local judge-image
 * 판정과 격리 자체는 judge-image/tests가 본다. 여기서는 워커가 띄우고 읽는 경로를 본다.
 */
@EnabledIf("imageAvailable")
class DockerRunnerTest {

    private static final String IMAGE = System.getenv().getOrDefault("JUDGE_IMAGE", "autota/judge-image:local");

    private final ResultAssembler assembler = new ResultAssembler(Fixtures.MAPPER);

    static boolean imageAvailable() {
        return docker("image", "inspect", IMAGE) == 0;
    }

    private static int docker(String... args) {
        try {
            String[] command = new String[args.length + 1];
            command[0] = "docker";
            System.arraycopy(args, 0, command, 1, args.length);
            Process process = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return process.waitFor(30, TimeUnit.SECONDS) ? process.exitValue() : -1;
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private static DockerRunner runner(String image) {
        return new DockerRunner(image, "docker", Duration.ofSeconds(30));
    }

    private Judgement judge(JudgeRequest request) throws RunnerException {
        RunOutput output = runner(IMAGE).run(request, Fixtures.json(request));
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
        CaseResult wrong = result.cases().get(2);
        assertThat(wrong.actualOutput()).isEqualTo("2\n");
        assertThat(wrong.cpuTimeMs()).isNotNull();
        assertThat(wrong.memoryKb()).isPositive();
    }

    @Test
    void 계약의_pytest_요청을_채점한다() throws Exception {
        byte[] body = Files.readAllBytes(Path.of("..", "contracts", "examples", "judge-request-pytest.json"));
        JudgeRequest request = Fixtures.MAPPER.readValue(body, JudgeRequest.class);

        Judgement result = assembler.assemble(request, runner(IMAGE).run(request, body));

        assertThat(result.cases()).extracting(CaseResult::verdict).containsExactly(Verdict.AC, Verdict.AC);
        assertThat(result.tamperSuspected()).isFalse();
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
        assertThat(result.verdict()).isEqualTo(Verdict.TLE);
    }

    @Test
    void 컨테이너가_요청을_거부하면_재시도하지_않는_실패다() {
        JudgeRequest request = Fixtures.request(1);
        byte[] broken = "{\"code\": 1}".getBytes(StandardCharsets.UTF_8);

        RunnerException e = catchThrowableOfType(RunnerException.class,
                () -> assembler.assemble(request, runner(IMAGE).run(request, broken)));

        assertThat(e.retryable()).isFalse();
        assertThat(e.getMessage()).contains("요청 형식 오류");
    }

    @Test
    void 이미지가_없으면_IMAGE_NOT_FOUND다() {
        JudgeRequest request = Fixtures.request(1);

        RunnerException e = catchThrowableOfType(RunnerException.class,
                () -> runner("autota/no-such-image:none").run(request, Fixtures.json(request)));

        assertThat(e.code()).isEqualTo(ErrorCode.IMAGE_NOT_FOUND);
        assertThat(e.retryable()).isTrue();
    }

    @Test
    void 끝난_컨테이너를_남기지_않는다() throws Exception {
        JudgeRequest request = Fixtures.request("print()", 1000, 64, List.of(new Testcase(1, "", "")));

        judge(request);

        Process list = new ProcessBuilder("docker", "ps", "--all", "--quiet",
                "--filter", "name=autota-judge-" + request.submissionId() + "-").start();
        String ids = new String(list.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(ids).isBlank();
    }

    @Test
    void 띄우는_옵션이_이미지_문서와_같다() {
        List<String> command = runner(IMAGE).runCommand("c", Fixtures.request(1));

        // judge-image/README.md "띄울 때 걸어야 하는 옵션". 하나라도 빠지면 격리가 뚫린다.
        assertThat(String.join(" ", command)).contains(
                "--network none", "--ipc none", "--read-only",
                "--tmpfs /work:rw,noexec,nosuid,nodev,size=64m,uid=10001,gid=10001,mode=700",
                "--user 10001:10001", "--cap-drop ALL", "--security-opt no-new-privileges",
                "--pids-limit 64", "--memory 320m", "--memory-swap 320m");
        assertThat(command).doesNotContain("--init", "--privileged");
    }
}
