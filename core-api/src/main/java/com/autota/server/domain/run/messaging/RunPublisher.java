package com.autota.server.domain.run.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 코드 실행 요청을 run.queue로 보낸다. 제출 채점(judge.queue)과 큐를 나눠 워커가 제출을 먼저 처리하게 한다.
 * 큐는 선언하지 않는다(definitions 파일이 만든다). 기본 exchange에 라우팅 키 = 큐 이름으로 보낸다.
 */
@Component
@RequiredArgsConstructor
public class RunPublisher {
    private static final String RUN_QUEUE = "run.queue";
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 브로커가 큐에 넣었다고 확인해 줄 때까지 기다린다. 거절, 큐 없음, 시간 초과는 예외로 올린다.
     * application.yml의 publisher-confirm-type, publisher-returns가 켜져 있어야 한다.
     */
    public void publish(RunRequest request) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        // 워커는 __TypeId__ 헤더가 아니라 AMQP type 속성으로 메시지 종류를 구분한다(contracts)
        props.setType("RunRequest");
        props.setMessageId(UUID.randomUUID().toString());
        CorrelationData correlation = new CorrelationData(props.getMessageId());
        rabbitTemplate.send("", RUN_QUEUE, new Message(objectMapper.writeValueAsBytes(request), props), correlation);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmqpException("실행 요청 확인을 기다리다 중단됐습니다", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AmqpException("실행 요청 확인을 받지 못했습니다", e);
        }
        if (!confirm.ack()) {
            throw new AmqpException("브로커가 실행 요청을 거절했습니다: " + confirm.reason());
        }
        // 큐가 없으면 브로커는 받았다고 답하고 메시지를 돌려보낸다.
        if (correlation.getReturned() != null) {
            throw new AmqpException("run.queue로 보낼 수 없습니다: " + correlation.getReturned().getReplyText());
        }
    }
}
