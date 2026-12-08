package com.autota.judge.runner;

import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.runner.Cli.Captured;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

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
        try {
            Captured run = docker(runCommand(name, request), requestJson,
                    RunLimits.timeout(request, runMargin), RunLimits.STDOUT_LIMIT);
            if (run.stdoutOverflowed()) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너의 출력이 상한을 넘었다");
            }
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
        String memory = RunLimits.memoryMb(request) + "m";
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

    private RunnerException startFailure(String stderr) {
        if (stderr.contains("No such image") || stderr.contains("Unable to find image")) {
            return RunnerException.retryable(ErrorCode.IMAGE_NOT_FOUND,
                    "채점 이미지가 없다: " + image);
        }
        return RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너를 띄우지 못했다: " + stderr);
    }

    /** 컨테이너의 종료 상태. 컨테이너가 없으면 null. */
    private State inspect(String name) throws RunnerException {
        Captured out = docker(List.of(dockerCommand, "inspect",
                "--format", "{{.State.Status}} {{.State.ExitCode}} {{.State.OOMKilled}}", name),
                null, COMMAND_TIMEOUT, Cli.SMALL);
        if (out.exitCode() != 0 || out.stdoutLines().isEmpty()) {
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
        // 중단 표시가 켜져 있으면 삭제 명령을 기다리지 못하고 바로 실패한다. 지우는 동안만 내려 둔다.
        boolean interrupted = Thread.interrupted();
        try {
            docker(List.of(dockerCommand, "rm", "--force", "--volumes", name), null, COMMAND_TIMEOUT, Cli.SMALL);
        } catch (RunnerException e) {
            log.warn("채점 컨테이너 {} 삭제 실패: {}", name, e.getMessage());
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private Captured docker(List<String> command, byte[] stdin, Duration timeout, int stdoutLimit)
            throws RunnerException {
        try {
            return Cli.run(command, stdin, timeout, stdoutLimit);
        } catch (IOException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "docker를 실행하지 못했다(" + dockerCommand + "): " + e.getMessage(), e);
        } catch (TimeoutException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "docker " + command.get(1) + "가 " + timeout.toSeconds() + "초 안에 끝나지 않았다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "docker를 기다리다 중단됐다", e);
        }
    }

    private record State(String status, int exitCode, boolean oomKilled) {

        boolean finished() {
            return "exited".equals(status) || "dead".equals(status);
        }
    }
}
