package com.autota.judge.consumer;

import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.RunRequest;
import com.autota.judge.message.RunResult;
import com.autota.judge.message.RunStarted;
import com.autota.judge.publisher.ResultPublisher;
import com.autota.judge.runner.JudgeRunner;
import com.autota.judge.runner.RunOutput;
import com.autota.judge.runner.RunnerException;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * run.queue를 소비한다(코드 실행, SUB-08). 제출 채점과 다른 점:
 * 재시도하지 않는다. 실패하면 FAILED를 한 번 보내고 끝낸다.
 * 제출 채점에 양보한다. judge.queue에 기다리는 제출이 있거나 채점 중이면 기다린다.
 * 오래된 요청은 버린다. core-api가 이미 실패로 돌렸으므로 실행해도 볼 사람이 없다.
 */
@Component
public class RunRequestListener {

    private static final Logger log = LoggerFactory.getLogger(RunRequestListener.class);

    private final JudgeRunner runner;
    private final ResultAssembler assembler;
    private final ResultPublisher publisher;
    private final RunnerGate gate;
    private final JudgeQueueProbe judgeQueue;
    private final ObjectMapper objectMapper;
    private final String workerId;
    private final Duration maxAge;
    private final Duration yieldInterval;

    public RunRequestListener(JudgeRunner runner, ResultAssembler assembler, ResultPublisher publisher,
                              RunnerGate gate, JudgeQueueProbe judgeQueue, ObjectMapper objectMapper,
                              @Value("${judge.worker-id}") String workerId,
                              @Value("${judge.run.max-age}") Duration maxAge,
                              @Value("${judge.run.yield-interval}") Duration yieldInterval) {
        this.runner = runner;
        this.assembler = assembler;
        this.publisher = publisher;
        this.gate = gate;
        this.judgeQueue = judgeQueue;
        this.objectMapper = objectMapper;
        this.workerId = workerId;
        this.maxAge = maxAge;
        this.yieldInterval = yieldInterval;
    }

    // 예외가 밖으로 나가도 수동 ack 모드에서는 컨테이너가 대신 응답하지 않는다. 모든 경로에서 직접 ack 또는 reject한다.
    @RabbitListener(queues = "run.queue", ackMode = "MANUAL")
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();

        RunRequest request = parse(message.getBody());
        if (request == null) {
            // 형식이 틀린 요청은 다시 받아도 같다. run.queue에는 dead letter 큐가 없어 그대로 사라진다.
            channel.basicReject(tag, false);
            return;
        }

        long runId = request.runId();
        try {
            if (!waitForTurn(request)) {
                channel.basicAck(tag, false);
                log.info("실행 {}은 요청한 지 {}초가 지나 버린다", runId, maxAge.toSeconds());
                return;
            }
        } catch (InterruptedException e) {
            // 워커가 내려가는 중이다. 다른 워커가 받도록 돌려보낸다.
            Thread.currentThread().interrupt();
            channel.basicReject(tag, true);
            return;
        }

        try {
            RunResult result;
            try {
                publisher.runStarted(new RunStarted(runId, workerId, now()));
                result = run(request, message.getBody());
            } finally {
                gate.leave();
            }
            publisher.runResult(result);
            log.info("실행 {} 끝: status={}", runId, result.status());
        } catch (RuntimeException e) {
            // 시작 알림이나 결과를 보내지 못했다. 다시 실행하지 않는다. core-api가 제한 시간 뒤 실패로 돌린다.
            log.error("실행 {}의 시작 알림이나 결과를 보내지 못했다", runId, e);
        }
        channel.basicAck(tag, false);
    }

    /**
     * 차례가 올 때까지 기다린다. 기다리는 제출이 없고 컨테이너 자리가 비어야 차례다.
     * 요청이 너무 오래되면 false. true로 돌아오면 자리를 잡은 상태다.
     */
    private boolean waitForTurn(RunRequest request) throws InterruptedException {
        Instant deadline = request.requestedAt().plus(maxAge);
        while (Instant.now().isBefore(deadline)) {
            // 수를 읽는 것과 자리를 잡는 것 사이에 제출이 들어올 수 있다. 그 제출은 이 실행 하나만 기다리면 된다.
            if (!judgeQueue.hasWaiting() && gate.tryEnter()) {
                if (Instant.now().isBefore(deadline)) {
                    return true;
                }
                gate.leave();
                return false;
            }
            Thread.sleep(yieldInterval.toMillis());
        }
        return false;
    }

    private RunResult run(RunRequest request, byte[] body) {
        long runId = request.runId();
        JudgeRequest judgeRequest = request.toJudgeRequest();
        try {
            RunOutput output = runner.run(judgeRequest, body);
            return RunResult.done(runId, workerId, now(), assembler.assemble(judgeRequest, output).cases());
        } catch (RunnerException e) {
            log.warn("실행 {} 실패: {}", runId, e.getMessage());
            return RunResult.failed(runId, workerId, now(), e.code(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("실행 {} 중 예외", runId, e);
            return RunResult.failed(runId, workerId, now(), ErrorCode.INTERNAL, e.toString());
        }
    }

    private RunRequest parse(byte[] body) {
        try {
            RunRequest request = objectMapper.readValue(body, RunRequest.class);
            String violation = request == null ? "본문이 비었다" : request.violation();
            if (violation == null) {
                return request;
            }
            log.error("계약을 어긴 RunRequest를 버린다: {}", violation);
        } catch (JacksonException e) {
            log.error("RunRequest를 읽지 못해 버린다: {}", e.getOriginalMessage());
        }
        return null;
    }

    private Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }
}
