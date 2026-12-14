package com.autota.judge.publisher;

import com.autota.judge.message.JudgeResult;
import com.autota.judge.message.JudgeStarted;
import com.autota.judge.message.RunResult;
import com.autota.judge.message.RunStarted;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * result.queue로 보낸다. 브로커가 큐에 넣었다고 확인한 뒤에 돌아온다. 거절, 큐 없음, 시간 초과는 예외로 올린다.
 * 호출한 쪽은 이 메서드가 끝난 뒤에 원래 메시지를 ack한다(contracts/README.md 소비자 공통).
 */
@Component
public class ResultPublisher {

    /** 기본 exchange에 라우팅 키 = 큐 이름으로 보낸다. 큐는 definitions로 만들어져 있다. */
    static final String RESULT_QUEUE = "result.queue";
    /** 코드 실행의 시작·결과는 제출 채점과 섞이지 않게 따로 보낸다. */
    static final String RUN_RESULT_QUEUE = "run.result.queue";

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final long confirmTimeoutMs;

    public ResultPublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper,
                           @Value("${judge.confirm-timeout}") Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.confirmTimeoutMs = confirmTimeout.toMillis();
    }

    public void started(JudgeStarted started) {
        send(RESULT_QUEUE, JudgeStarted.TYPE, started);
    }

    public void result(JudgeResult result) {
        send(RESULT_QUEUE, JudgeResult.TYPE, result);
    }

    public void runStarted(RunStarted started) {
        send(RUN_RESULT_QUEUE, RunStarted.TYPE, started);
    }

    public void runResult(RunResult result) {
        send(RUN_RESULT_QUEUE, RunResult.TYPE, result);
    }

    private void send(String queue, String type, Object payload) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding("UTF-8");
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        // result.queue에는 세 종류가 섞여 가므로 받는 쪽이 type으로 구분한다.
        properties.setType(type);
        properties.setMessageId(UUID.randomUUID().toString());
        Message message = new Message(objectMapper.writeValueAsBytes(payload), properties);

        // application.yml의 publisher-confirm-type=correlated, publisher-returns=true가 켜져 있어야 한다.
        CorrelationData correlation = new CorrelationData(properties.getMessageId());
        rabbitTemplate.send("", queue, message, correlation);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmqpException(type + " 발행 확인을 기다리다 중단됐다", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AmqpException("브로커가 " + type + " 발행을 확인하지 않았다", e);
        }
        if (!confirm.ack()) {
            throw new AmqpException("브로커가 " + type + " 발행을 거절했다: " + confirm.reason());
        }
        // 큐가 없으면 브로커는 받았다고 답하고 메시지를 돌려보낸다. 확인만 보면 결과가 사라진다.
        if (correlation.getReturned() != null) {
            throw new AmqpException(queue + "로 보낼 수 없다: " + correlation.getReturned().getReplyText());
        }
    }
}
