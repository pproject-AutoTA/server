package com.autota.judge.runner;

import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.runner.Cli.Captured;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * K8s Job으로 채점 컨테이너를 띄운다. 운영용이다(ADR 0006).
 *
 * DockerRunner와 같은 방식으로 kubectl CLI를 부른다. Job을 만들고, Pod가 뜨면 `kubectl attach -i`로
 * 요청을 표준 입력에 넣고, 표준 출력과 종료 상태를 받은 뒤 Job을 지운다.
 * 요청을 파일로 마운트하지 않는 이유: 학생 코드가 같은 사용자로 돌아 기대 출력을 읽을 수 있다.
 */
@Component
@ConditionalOnProperty(name = "judge.runner", havingValue = "kubernetes")
public class KubernetesRunner implements JudgeRunner, InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(KubernetesRunner.class);

    private static final String CONTAINER = "judge";
    /** 채점 Job과 Pod에 붙이는 레이블. 워커가 뜰 때 이 레이블로 남은 Job을 찾는다. */
    private static final String JOB_LABEL = "app";
    private static final String JOB_LABEL_VALUE = "judge";
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);
    /** attach가 끝난 뒤 kubelet이 종료 상태를 올릴 때까지 기다리는 시간. */
    private static final Duration EXIT_WAIT = Duration.ofSeconds(20);
    /** 워커가 지우지 못한 Job을 클러스터가 지우는 시간(초). */
    private static final int TTL_SECONDS = 300;
    /** 이미지를 받지 못했을 때 컨테이너가 머무는 상태. */
    private static final Set<String> IMAGE_FAILURES =
            Set.of("ErrImagePull", "ImagePullBackOff", "InvalidImageName", "ErrImageNeverPull");
    /** 기다려도 풀리지 않는 기동 실패. 시간을 다 쓰지 않고 바로 알린다. */
    private static final Set<String> START_FAILURES =
            Set.of("CreateContainerConfigError", "CreateContainerError", "RunContainerError");

    private final ObjectMapper objectMapper;
    private final String image;
    private final Duration runMargin;
    private final String kubectl;
    private final String namespace;
    private final Duration startTimeout;
    private final String cpu;
    private final String imagePullPolicy;
    private final String imagePullSecret;
    private final String nodePool;

    public KubernetesRunner(ObjectMapper objectMapper,
                            @Value("${judge.image}") String image,
                            @Value("${judge.run-margin}") Duration runMargin,
                            @Value("${judge.kubernetes.kubectl-command}") String kubectl,
                            @Value("${judge.kubernetes.namespace}") String namespace,
                            @Value("${judge.kubernetes.start-timeout}") Duration startTimeout,
                            @Value("${judge.kubernetes.cpu}") String cpu,
                            @Value("${judge.kubernetes.image-pull-policy}") String imagePullPolicy,
                            @Value("${judge.kubernetes.image-pull-secret}") String imagePullSecret,
                            @Value("${judge.kubernetes.node-pool}") String nodePool) {
        this.objectMapper = objectMapper;
        this.image = image;
        this.runMargin = runMargin;
        this.kubectl = kubectl;
        this.namespace = namespace;
        this.startTimeout = startTimeout;
        this.cpu = cpu;
        this.imagePullPolicy = imagePullPolicy;
        this.imagePullSecret = imagePullSecret;
        this.nodePool = nodePool;
    }

    /** 워커가 뜰 때 한 번 돈다. 큐 소비는 빈이 모두 만들어진 뒤에 시작하므로 첫 채점보다 먼저다. */
    @Override
    public void afterPropertiesSet() {
        deleteLeftoverJobs();
    }

    /**
     * 앞선 워커가 지우지 못한 Job을 지운다. 워커가 채점 중에 죽으면 Job이 activeDeadlineSeconds까지 남는데,
     * 채점 노드에는 Pod가 하나만 들어가서 그동안 새 Job이 뜨지 못하고 SCHEDULE_TIMEOUT으로 시도 횟수를 쓴다.
     * 워커가 1개라는 전제다(deploy/judge-worker/deployment.yaml). 여럿이면 다른 워커가 채점 중인 Job까지 지운다.
     * 실패해도 워커는 뜬다. 남은 Job은 전처럼 클러스터가 지운다.
     */
    void deleteLeftoverJobs() {
        try {
            Captured out = kubectl(List.of("delete", "jobs", "-l", JOB_LABEL + "=" + JOB_LABEL_VALUE,
                    "--ignore-not-found", "--wait=false", "-o", "name"), null, COMMAND_TIMEOUT, Cli.SMALL);
            if (out.exitCode() != 0) {
                log.warn("남은 채점 Job을 지우지 못했다: {}", out.stderr());
            } else if (!out.stdout().isBlank()) {
                log.warn("앞선 워커가 남긴 채점 Job을 지웠다: {}", String.join(" ", out.stdout().lines().toList()));
            }
        } catch (RunnerException e) {
            log.warn("남은 채점 Job을 지우지 못했다: {}", e.getMessage());
        }
    }

    @Override
    public RunOutput run(JudgeRequest request, byte[] requestJson) throws RunnerException {
        String name = "judge-" + request.submissionId() + "-" + UUID.randomUUID().toString().substring(0, 8);
        Duration timeout = RunLimits.timeout(request, runMargin);
        try {
            create(name, request, timeout);
            String pod = awaitRunning(name);
            // 컨테이너는 표준 입력이 닫힐 때까지 기다리고 있다. attach가 요청을 넣고 닫는다.
            Captured attach = kubectl(List.of("attach", "-i", "-q", pod, "-c", CONTAINER),
                    requestJson, timeout, RunLimits.STDOUT_LIMIT);
            // attach는 컨테이너의 종료 코드를 따라가지 않는다. 0이 아니면 연결이 실패했거나 끊긴 것이다.
            // 요청이 잘린 채 들어갔을 수 있으므로 컨테이너의 결과를 믿지 않고 다시 한다.
            if (attach.exitCode() != 0) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너와 연결이 끊겼다: " + attach.stderr());
            }
            if (attach.stdoutOverflowed()) {
                throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너의 출력이 상한을 넘었다");
            }
            JsonNode exit = awaitTerminated(pod, attach.stderr());
            return new RunOutput(exit.path("exitCode").asInt(-1),
                    "OOMKilled".equals(exit.path("reason").asString("")),
                    attach.stdoutLines(), attach.stderr());
        } finally {
            delete(name);
        }
    }

    /**
     * 띄우는 Job. 격리 항목은 docs/architecture.md §4의 운영 열을 따른다.
     * 네트워크 차단은 Pod에 적을 수 없어 judge 네임스페이스의 NetworkPolicy가 건다.
     * 프로세스 수 제한도 Pod에 적을 수 없다. 노드 풀 kubelet 설정으로 걸어야 하는데 아직 걸지 않았다(README.md).
     */
    Map<String, Object> job(String name, JudgeRequest request, Duration timeout) {
        String memory = RunLimits.memoryMb(request) + "Mi";
        Map<String, Object> resources = Map.of("memory", memory, "cpu", cpu);

        Map<String, Object> container = new LinkedHashMap<>();
        container.put("name", CONTAINER);
        container.put("image", image);
        container.put("imagePullPolicy", imagePullPolicy);
        // attach로 표준 입력을 넣는다. stdinOnce라 attach가 입력을 닫으면 컨테이너도 EOF를 받는다.
        container.put("stdin", true);
        container.put("stdinOnce", true);
        container.put("securityContext", Map.of(
                "allowPrivilegeEscalation", false,
                "readOnlyRootFilesystem", true,
                "capabilities", Map.of("drop", List.of("ALL"))));
        // request = limit. 다른 Pod에 밀려 쫓겨나지 않고, 메모리 상한을 넘으면 OOMKilled로 끝난다.
        container.put("resources", Map.of("requests", resources, "limits", resources));
        container.put("volumeMounts", List.of(Map.of("name", "work", "mountPath", "/work")));

        Map<String, Object> pod = new LinkedHashMap<>();
        pod.put("restartPolicy", "Never");
        // 실행 스크립트는 PID 1이라 SIGTERM을 받지 않는다. 지울 때 기다리지 않고 바로 끝낸다.
        pod.put("terminationGracePeriodSeconds", 0);
        // 학생 코드에 클러스터 API 토큰과 서비스 주소를 주지 않는다.
        pod.put("automountServiceAccountToken", false);
        pod.put("enableServiceLinks", false);
        pod.put("securityContext", Map.of(
                "runAsNonRoot", true,
                "runAsUser", 10001,
                "runAsGroup", 10001,
                "seccompProfile", Map.of("type", "RuntimeDefault")));
        pod.put("containers", List.of(container));
        // 작업 디렉터리. 메모리에 두므로 여기 쓴 파일도 메모리 상한에 들어간다.
        pod.put("volumes", List.of(Map.of("name", "work",
                "emptyDir", Map.of("medium", "Memory", "sizeLimit", "64Mi"))));
        if (!imagePullSecret.isBlank()) {
            pod.put("imagePullSecrets", List.of(Map.of("name", imagePullSecret)));
        }
        if (!nodePool.isBlank()) {
            // 채점 노드 풀에만 올린다. 풀에는 다른 워크로드가 못 오게 taint가 걸려 있다(infra/terraform).
            pod.put("nodeSelector", Map.of("autota/pool", nodePool));
            pod.put("tolerations", List.of(Map.of(
                    "key", "autota/judge", "operator", "Equal", "value", "true", "effect", "NoSchedule")));
        }

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("backoffLimit", 0);
        // 워커가 죽어 표준 입력을 넣지 못하면 컨테이너가 계속 기다린다. 클러스터가 끊고 지운다.
        spec.put("activeDeadlineSeconds", startTimeout.plus(timeout).toSeconds());
        spec.put("ttlSecondsAfterFinished", TTL_SECONDS);
        spec.put("template", Map.of(
                "metadata", Map.of("labels", Map.of(JOB_LABEL, JOB_LABEL_VALUE)),
                "spec", pod));

        Map<String, Object> job = new LinkedHashMap<>();
        job.put("apiVersion", "batch/v1");
        job.put("kind", "Job");
        job.put("metadata", Map.of("name", name, "labels", Map.of(JOB_LABEL, JOB_LABEL_VALUE)));
        job.put("spec", spec);
        return job;
    }

    private void create(String name, JudgeRequest request, Duration timeout) throws RunnerException {
        byte[] manifest = objectMapper.writeValueAsBytes(job(name, request, timeout));
        Captured out = kubectl(List.of("create", "-f", "-"), manifest, COMMAND_TIMEOUT, Cli.SMALL);
        if (out.exitCode() != 0) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 Job을 만들지 못했다: " + out.stderr());
        }
    }

    /** Job의 Pod가 뜰 때까지 기다린다. Pod 이름을 돌려준다. */
    private String awaitRunning(String jobName) throws RunnerException {
        long deadline = System.nanoTime() + startTimeout.toNanos();
        String last = "Pod가 만들어지지 않았다";
        while (System.nanoTime() < deadline) {
            JsonNode pod = getJson(List.of("get", "pods", "-l", "job-name=" + jobName, "-o", "json")).path("items").path(0);
            if (!pod.isMissingNode()) {
                JsonNode state = pod.path("status").path("containerStatuses").path(0).path("state");
                if (state.has("running")) {
                    return pod.path("metadata").path("name").asString("");
                }
                String waiting = state.path("waiting").path("reason").asString("");
                if (IMAGE_FAILURES.contains(waiting)) {
                    throw RunnerException.retryable(ErrorCode.IMAGE_NOT_FOUND,
                            "채점 이미지를 받지 못했다(" + waiting + "): " + image);
                }
                if (START_FAILURES.contains(waiting)) {
                    throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너를 띄우지 못했다(" + waiting + "): "
                            + state.path("waiting").path("message").asString(""));
                }
                if (state.has("terminated")) {
                    throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                            "채점 컨테이너가 요청을 받기 전에 끝났다: " + state.path("terminated"));
                }
                last = "phase=" + pod.path("status").path("phase").asString("") + " " + waiting;
            }
            pause();
        }
        throw RunnerException.retryable(ErrorCode.SCHEDULE_TIMEOUT,
                "채점 Pod가 " + startTimeout.toSeconds() + "초 안에 뜨지 않았다(" + last.strip() + ")");
    }

    /** 컨테이너의 종료 상태(exitCode, reason). */
    private JsonNode awaitTerminated(String pod, String attachError) throws RunnerException {
        long deadline = System.nanoTime() + EXIT_WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode terminated = getJson(List.of("get", "pod", pod, "-o", "json"))
                    .path("status").path("containerStatuses").path(0).path("state").path("terminated");
            if (!terminated.isMissingNode()) {
                return terminated;
            }
            pause();
        }
        // attach가 끊겼는데 컨테이너는 살아 있다. 결과를 다 받지 못했으므로 다시 한다.
        throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 컨테이너가 끝나지 않았다: " + attachError);
    }

    private void delete(String name) {
        // 중단 표시가 켜져 있으면 삭제 명령을 기다리지 못하고 바로 실패한다. 지우는 동안만 내려 둔다.
        boolean interrupted = Thread.interrupted();
        try {
            Captured out = kubectl(List.of("delete", "job", name, "--ignore-not-found", "--wait=false"),
                    null, COMMAND_TIMEOUT, Cli.SMALL);
            if (out.exitCode() != 0) {
                log.warn("채점 Job {} 삭제 실패: {}", name, out.stderr());
            }
        } catch (RunnerException e) {
            // 남은 Job은 ttlSecondsAfterFinished가 지운다.
            log.warn("채점 Job {} 삭제 실패: {}", name, e.getMessage());
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private JsonNode getJson(List<String> args) throws RunnerException {
        Captured out = kubectl(args, null, COMMAND_TIMEOUT, 1 << 20);
        if (out.exitCode() != 0) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "kubectl " + args.getFirst() + " 실패: " + out.stderr());
        }
        try {
            return objectMapper.readTree(out.stdout());
        } catch (JacksonException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "kubectl 출력을 읽지 못했다: " + e.getMessage(), e);
        }
    }

    private Captured kubectl(List<String> args, byte[] stdin, Duration timeout, int stdoutLimit)
            throws RunnerException {
        List<String> command = new ArrayList<>(List.of(kubectl, "--namespace", namespace));
        command.addAll(args);
        try {
            return Cli.run(command, stdin, timeout, stdoutLimit);
        } catch (IOException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "kubectl을 실행하지 못했다(" + kubectl + "): " + e.getMessage(), e);
        } catch (TimeoutException e) {
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR,
                    "kubectl " + args.getFirst() + "가 " + timeout.toSeconds() + "초 안에 끝나지 않았다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "kubectl을 기다리다 중단됐다", e);
        }
    }

    private static void pause() throws RunnerException {
        try {
            Thread.sleep(POLL_INTERVAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw RunnerException.retryable(ErrorCode.RUNNER_ERROR, "채점 Pod를 기다리다 중단됐다", e);
        }
    }
}
