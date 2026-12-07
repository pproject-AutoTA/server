package com.autota.judge.runner;

import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 호스트 Docker로 채점 컨테이너를 띄운다. 로컬 전용이다(ADR 0006).
 *
 * docker CLI를 부른다. `docker run -i`가 표준 입력을 닫아 주는 동작이 judge-image 테스트로 확인돼 있고,
 * 띄우는 옵션을 judge-image/README.md와 한 줄씩 맞춰 볼 수 있다.
 */
@Component
@ConditionalOnProperty(name = "judge.runner", havingValue = "docker", matchIfMissing = true)
public class DockerRunner implements JudgeRunner {

    private static final Logger log = LoggerFactory.getLogger(DockerRunner.class);

    /** 컨테이너 메모리 상한에 얹는 값(MB). 요청 파싱과 메모리 감시 간격의 틈을 받는다. */
    static final int MEMORY_OVERHEAD_MB = 256;
    /** 실행 스크립트의 벽시계 상한과 같은 식이다: 제한 × 3 + 2초 (judge-image/run.py). */
    private static final int WALL_FACTOR = 3;
    private static final Duration WALL_EXTRA = Duration.ofSeconds(2);
    /** 케이스 결과 한 줄은 수 KB다. 이보다 길면 정상 출력이 아니다. */
    private static final int STDOUT_LIMIT = 16 << 20;
    private static final int STDERR_LIMIT = 4096;
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);

    private final String image;
    private final String dockerCommand;
    private final Duration runMargin;

    public DockerRunner(@Value("${judge.image}") String image,
                        @Value("${judge.docker-command}") String dockerCommand,
                        @Value("${judge.run-margin}") Duration runMargin) {
        this.image = image;
        this.dockerCommand = dockerCommand;
        this.runMargin = runMargin;
    }

    @Override
    public RunOutput run(JudgeRequest request, byte[] requestJson) throws RunnerException {
        String name = "autota-judge-" + request.submissionId() + "-" + UUID.randomUUID().toString().substring(0, 8);
        Duration timeout = runTimeout(request);
        try {
            Captured run = runContainer(name, request, requestJson, timeout);
            State state = inspect(name);
            if (state == null) {
                // 컨테이너가 만들어지지도 않았다. docker 자신의 오류다.
                throw startFailure(run.stderr());
            }
            if (!state.finished()) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                        "채점 컨테이너가 끝나지 않았다(status=" + state.status() + "): " + run.stderr());
            }
            return new RunOutput(state.exitCode(), state.oomKilled(), run.stdoutLines(), run.stderr());
        } finally {
            remove(name);
        }
    }

    /** 띄울 때 거는 옵션. judge-image/README.md의 "띄울 때 걸어야 하는 옵션"과 같아야 한다. */
    List<String> runCommand(String name, JudgeRequest request) {
        String memory = (request.memoryLimitMb() + MEMORY_OVERHEAD_MB) + "m";
        return List.of(
                dockerCommand, "run",
                "--name", name,
                "-i",
                // 이미지는 미리 받아 둔다. 없을 때 레지스트리를 뒤지며 기다리지 않는다.
                "--pull", "never",
                "--network", "none",
                "--ipc", "none",
                "--read-only",
                "--tmpfs", "/work:rw,noexec,nosuid,nodev,size=64m,uid=10001,gid=10001,mode=700",
                "--user", "10001:10001",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "--pids-limit", "64",
                "--memory", memory,
                "--memory-swap", memory,
                image);
    }

    /** 모든 케이스가 벽시계 상한까지 가는 최악의 경우에 여유를 더한 시간. */
    Duration runTimeout(JudgeRequest request) {
        Duration perCase = Duration.ofMillis((long) request.cpuTimeLimitMs() * WALL_FACTOR).plus(WALL_EXTRA);
        return perCase.multipliedBy(request.testcases().size()).plus(runMargin);
    }

    private Captured runContainer(String name, JudgeRequest request, byte[] requestJson, Duration timeout)
            throws RunnerException {
        Process process = start(runCommand(name, request));
        Drain stdout = new Drain(process.getInputStream(), STDOUT_LIMIT, "judge-stdout");
        Drain stderr = new Drain(process.getErrorStream(), STDERR_LIMIT, "judge-stderr");
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(requestJson);
        } catch (IOException e) {
            // 컨테이너가 요청을 다 읽기 전에 끝났다. 원인은 아래 종료 상태로 판단한다.
            log.debug("채점 컨테이너 표준 입력 쓰기 실패: {}", e.getMessage());
        }
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                        "채점 컨테이너가 " + timeout.toSeconds() + "초 안에 끝나지 않았다");
            }
            stdout.join();
            stderr.join();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점을 기다리다 중단됐다", e);
        }
        if (stdout.overflowed()) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너의 출력이 상한을 넘었다");
        }
        return new Captured(stdout.text().lines().filter(line -> !line.isBlank()).toList(), stderr.text().strip());
    }

    private RunnerException startFailure(String stderr) {
        if (stderr.contains("No such image") || stderr.contains("Unable to find image")) {
            return RunnerException.retryable(ErrorCode.IMAGE_NOT_FOUND,
                    "채점 이미지가 없다: " + image);
        }
        return RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너를 띄우지 못했다: " + stderr);
    }

    /** 컨테이너의 종료 상태. 컨테이너가 없으면 null. */
    private State inspect(String name) throws RunnerException {
        Captured out = exec(List.of(dockerCommand, "inspect",
                "--format", "{{.State.Status}} {{.State.ExitCode}} {{.State.OOMKilled}}", name));
        if (out == null || out.stdoutLines().isEmpty()) {
            return null;
        }
        String[] parts = out.stdoutLines().getFirst().trim().split(" ");
        if (parts.length != 3) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker inspect 출력을 읽지 못했다: " + out.stdoutLines());
        }
        try {
            return new State(parts[0], Integer.parseInt(parts[1]), Boolean.parseBoolean(parts[2]));
        } catch (NumberFormatException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker inspect 출력을 읽지 못했다: " + out.stdoutLines());
        }
    }

    private void remove(String name) {
        try {
            exec(List.of(dockerCommand, "rm", "--force", "--volumes", name));
        } catch (RunnerException e) {
            log.warn("채점 컨테이너 {} 삭제 실패: {}", name, e.getMessage());
        }
    }

    /** 짧게 끝나는 docker 명령을 실행한다. 종료 코드가 0이 아니면 null. */
    private Captured exec(List<String> command) throws RunnerException {
        Process process = start(command);
        Drain stdout = new Drain(process.getInputStream(), STDERR_LIMIT, "docker-stdout");
        Drain stderr = new Drain(process.getErrorStream(), STDERR_LIMIT, "docker-stderr");
        try {
            process.getOutputStream().close();
            if (!process.waitFor(COMMAND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker 명령이 응답하지 않는다: " + command.get(1));
            }
            stdout.join();
            stderr.join();
        } catch (IOException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker 명령 실행 실패: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker 명령을 기다리다 중단됐다", e);
        }
        if (process.exitValue() != 0) {
            return null;
        }
        return new Captured(stdout.text().lines().toList(), stderr.text().strip());
    }

    private Process start(List<String> command) throws RunnerException {
        try {
            return new ProcessBuilder(new ArrayList<>(command)).start();
        } catch (IOException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "docker를 실행하지 못했다(" + dockerCommand + "): " + e.getMessage(), e);
        }
    }

    private record Captured(List<String> stdoutLines, String stderr) {
    }

    private record State(String status, int exitCode, boolean oomKilled) {

        boolean finished() {
            return "exited".equals(status) || "dead".equals(status);
        }
    }

    /** 스트림을 끝까지 읽는다. 읽기를 멈추면 상대 프로세스가 쓰다가 막히므로 상한을 넘어도 계속 읽는다. */
    private static final class Drain {

        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        private final Thread thread;
        private volatile boolean overflowed;

        Drain(InputStream in, int limit, String threadName) {
            thread = Thread.ofVirtual().name(threadName).start(() -> {
                byte[] buffer = new byte[8192];
                try (in) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        int room = limit - kept.size();
                        if (read > room) {
                            overflowed = true;
                        }
                        if (room > 0) {
                            kept.write(buffer, 0, Math.min(read, room));
                        }
                    }
                } catch (IOException e) {
                    // 프로세스를 강제로 끝내면 스트림이 닫힌다. 읽은 데까지만 쓴다.
                }
            });
        }

        void join() throws InterruptedException {
            thread.join();
        }

        boolean overflowed() {
            return overflowed;
        }

        String text() {
            return kept.toString(StandardCharsets.UTF_8);
        }
    }
}
