package com.autota.judge.consumer;

import com.autota.judge.judge.ResultAssembler;
import com.autota.judge.judge.ResultAssembler.Judgement;
import com.autota.judge.message.JudgeRequest;
import com.autota.judge.message.JudgeResult;
import com.autota.judge.message.JudgeResult.ErrorCode;
import com.autota.judge.message.JudgeStarted;
import com.autota.judge.publisher.ResultPublisher;
import com.autota.judge.runner.JudgeRunner;
import com.autota.judge.runner.RunOutput;
import com.autota.judge.runner.RunnerException;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * judge.queue를 소비한다. 한 번에 한 건만 받고(prefetch 1), 결과를 발행한 뒤에 ack한다.
 * 재시도 규칙은 contracts/README.md "실패 처리 (judge-worker)"를 그대로 따른다.
 */
@Component
public class JudgeRequestListener {

    private static final Logger log = LoggerFactory.getLogger(JudgeRequestListener.class);

    /** 이 횟수째 시도도 실패하면 FAILED를 보낸다. 브로커의 delivery-limit 3과 같은 카운터를 본다. */
    static final int MAX_ATTEMPTS = 4;
    static final String DELIVERY_COUNT_HEADER = "x-delivery-count";

    private final JudgeRunner runner;
    private final ResultAssembler assembler;
    private final ResultPublisher publisher;
    private final RunnerGate gate;
    private final ObjectMapper objectMapper;
    private final String workerId;

    public JudgeRequestListener(JudgeRunner runner, ResultAssembler assembler, ResultPublisher publisher,
                                RunnerGate gate, ObjectMapper objectMapper, @Value("${judge.worker-id}") String workerId) {
        this.runner = runner;
        this.assembler = assembler;
        this.publisher = publisher;
        this.gate = gate;
        this.objectMapper = objectMapper;
        this.workerId = workerId;
    }

    // 예외가 밖으로 나가도 수동 ack 모드에서는 컨테이너가 대신 응답하지 않는다. 모든 경로에서 직접 ack 또는 reject한다.
    @RabbitListener(queues = "judge.queue", ackMode = "MANUAL")
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();

        JudgeRequest request = parse(message.getBody());
        if (request == null) {
            // 형식이 틀린 요청은 다시 받아도 같다. dead letter로 보낸다.
            channel.basicReject(tag, false);
            return;
        }

        int attempt = attempt(message.getMessageProperties());
        long submissionId = request.submissionId();
        try {
            JudgeResult result;
            // 코드 실행(run.queue)이 컨테이너를 쓰는 중이면 끝날 때까지 기다린다.
            gate.enter();
            try {
                publisher.started(new JudgeStarted(submissionId, attempt, workerId, now()));
                result = judge(request, message.getBody(), attempt);
            } finally {
                gate.leave();
            }
            publisher.result(result);
            channel.basicAck(tag, false);
            log.info("제출 {} 채점 끝: status={} verdict={} attempt={}",
                    submissionId, result.status(), result.verdict(), attempt);
        } catch (InterruptedException e) {
            // 워커가 내려가는 중이다. 다른 워커가 받도록 돌려보낸다.
            Thread.currentThread().interrupt();
            channel.basicReject(tag, true);
        } catch (RetryLater e) {
            // basic.nack는 delivery-count를 올리지 않아 한도가 걸리지 않는다. 반드시 reject를 쓴다.
            channel.basicReject(tag, true);
            log.warn("제출 {} 채점 실패, 다시 시도한다(attempt={}): {}", submissionId, attempt, e.getMessage());
        } catch (RuntimeException e) {
            // 결과를 보내지 못했다(브로커 발행 실패 등). ack하면 제출이 대기 상태로 남으므로 돌려보낸다.
            // 마지막 시도였다면 브로커가 delivery-limit으로 judge.dlq에 넣고 core-api가 FAILED로 바꾼다.
            channel.basicReject(tag, true);
            log.error("제출 {} 결과를 보내지 못했다(attempt={})", submissionId, attempt, e);
        }
    }

    /** 채점하고 보낼 결과를 만든다. 다시 시도할 실패면 RetryLater를 던진다. */
    private JudgeResult judge(JudgeRequest request, byte[] body, int attempt) {
        long submissionId = request.submissionId();
        ErrorCode code;
        String reason;
        boolean retryable;
        try {
            RunOutput output = runner.run(request, body);
            Judgement judgement = assembler.assemble(request, output);
            return JudgeResult.done(submissionId, attempt, workerId, now(), judgement.verdict(), judgement.cases(),
                    judgement.tamperSuspected());
        } catch (RunnerException e) {
            code = e.code();
            reason = e.getMessage();
            retryable = e.retryable();
        } catch (RuntimeException e) {
            log.error("제출 {} 채점 중 예외", submissionId, e);
            code = ErrorCode.INTERNAL;
            reason = e.toString();
            retryable = true;
        }
        if (retryable && attempt < MAX_ATTEMPTS) {
            throw new RetryLater(reason);
        }
        return JudgeResult.failed(submissionId, attempt, workerId, now(), code, reason);
    }

    private JudgeRequest parse(byte[] body) {
        try {
            JudgeRequest request = objectMapper.readValue(body, JudgeRequest.class);
            String violation = request == null ? "본문이 비었다" : request.violation();
            if (violation == null) {
                return request;
            }
            log.error("계약을 어긴 JudgeRequest를 버린다: {}", violation);
        } catch (JacksonException e) {
            log.error("JudgeRequest를 읽지 못해 버린다: {}", e.getOriginalMessage());
        }
        return null;
    }

    /**
     * 몇 번째 시도인지. x-delivery-count는 실패한 전달 횟수라 1을 더한다.
     * 헤더가 없는데 재전달이면 횟수를 알 수 없으므로 마지막 시도로 본다(무한 재시도보다 실패가 낫다).
     */
    static int attempt(MessageProperties properties) {
        Object count = properties.getHeader(DELIVERY_COUNT_HEADER);
        if (count instanceof Number number) {
            return (int) Math.clamp(number.longValue() + 1, 1, MAX_ATTEMPTS);
        }
        return Boolean.TRUE.equals(properties.isRedelivered()) ? MAX_ATTEMPTS : 1;
    }

    private Instant now() {
        // 계약의 예시처럼 초 단위로 맞춘다.
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    /** 이번 시도는 실패했지만 한도가 남았다. 메시지를 큐로 돌려보낸다. */
    private static final class RetryLater extends RuntimeException {

        RetryLater(String message) {
            super(message, null, false, false);
        }
    }
}
