package com.autota.server.domain.submission.messaging;

import com.autota.server.domain.submission.service.JudgeResultService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Objects;

/**
 * 채점 결과를 받는다. 큐는 선언하지 않는다(definitions 파일이 만든다).
 * 소비 규칙은 contracts/README.md "소비자 공통"을 따른다: 수동 ack, DB에 반영한 뒤 ack, 읽지 못한 메시지는 dead letter.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgeResultListener {
    /** judge.queue의 x-delivery-limit. 채점 재시도는 이보다 많을 수 없다. */
    private static final int MAX_RETRIES = 3;

    private final JudgeResultService judgeResultService;
    private final ObjectMapper objectMapper;

    /** result.queue에는 여러 종류가 섞여 오므로 __TypeId__ 헤더가 아니라 AMQP type 속성으로 나눈다. */
    @RabbitListener(queues = "result.queue", ackMode = "MANUAL")
    public void onResult(Message message, Channel channel) throws IOException {
        respond(message, channel, () -> {
            String type = message.getMessageProperties().getType();
            switch (String.valueOf(type)) {
                case "JudgeStarted" -> judgeResultService.started(read(message, JudgeStarted.class).submissionId());
                case "JudgeResult" -> judgeResultService.apply(read(message, JudgeResult.class));
                // LintResult(S1)는 아직 받는 코드가 없다. 버리지 않고 result.dlq에 남긴다.
                default -> throw new IllegalArgumentException("받지 않는 메시지 종류: " + type);
            }
        });
    }

    /** 워커가 결과를 보내지 못한 채 전달 한도를 넘긴 채점 요청. 본문은 JudgeRequest 그대로다. */
    @RabbitListener(queues = "judge.dlq", ackMode = "MANUAL")
    public void onDeadLetter(Message message, Channel channel) throws IOException {
        respond(message, channel, () -> {
            MessageProperties properties = message.getMessageProperties();
            JsonNode submissionId = objectMapper.readTree(message.getBody()).path("submissionId");
            if (!submissionId.canConvertToLong()) {
                throw new IllegalArgumentException("submissionId가 없는 dead letter");
            }
            judgeResultService.failed(submissionId.longValue(), retryCount(properties),
                    Objects.toString(properties.getHeader("x-first-death-reason"), "dead_letter"));
        });
    }

    // 수동 ack 모드에서는 예외가 밖으로 나가도 컨테이너가 대신 응답하지 않는다. 모든 경로에서 직접 ack 또는 reject한다.
    private void respond(Message message, Channel channel, Runnable work) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        String type = message.getMessageProperties().getType();
        try {
            work.run();
            // 이미 반영된 결과와 없는 제출의 결과도 다시 받을 이유가 없어 ack한다.
            channel.basicAck(tag, false);
        } catch (JacksonException | IllegalArgumentException e) {
            // 형식이 틀린 메시지는 다시 받아도 같다.
            log.error("읽지 못한 메시지를 버린다(type={}): {}", type, e.getMessage());
            channel.basicReject(tag, false);
        } catch (RuntimeException e) {
            // basic.nack는 delivery-count를 올리지 않아 한도가 걸리지 않는다. 반드시 reject를 쓴다.
            // shortcut: 장애가 재전달 한도보다 길면 결과가 result.dlq로 빠지고 제출이 RUNNING에 남는다, 실제로 생기면 result.dlq를 다시 넣는 절차를 만든다
            // shortcut: judge.dlq는 dead letter 큐가 없어 전달 횟수가 기본 한도(20)를 넘으면 브로커가 버린다, infra에서 judge.dlq 한도를 없애면 지운다
            log.error("메시지를 반영하지 못해 큐로 돌려보낸다(type={})", type, e);
            channel.basicReject(tag, true);
        }
    }

    private <T> T read(Message message, Class<T> type) {
        T value = objectMapper.readValue(message.getBody(), type);
        if (value == null) {
            throw new IllegalArgumentException("본문이 비었다");
        }
        return value;
    }

    /**
     * RabbitMQ 4.3은 한도를 넘겨 dead letter된 메시지에 x-delivery-count(실패한 전달 횟수)를 남긴다.
     * 재시도 횟수는 거기서 첫 전달을 뺀 값이다. 헤더가 없으면 알 수 없어 0으로 둔다.
     * judge.dlq에서 되돌린 횟수도 같은 헤더에 더해지므로 채점 재시도 한도로 자른다.
     */
    private static int retryCount(MessageProperties properties) {
        Object count = properties.getHeader("x-delivery-count");
        return count instanceof Number number ? Math.clamp(number.longValue() - 1, 0, MAX_RETRIES) : 0;
    }
}
