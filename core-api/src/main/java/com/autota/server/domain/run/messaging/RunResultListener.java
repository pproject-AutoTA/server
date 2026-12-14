package com.autota.server.domain.run.messaging;

import com.autota.server.domain.run.service.RunResultService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * 코드 실행의 시작 알림과 결과를 받는다. 큐는 선언하지 않는다(definitions 파일이 만든다).
 * 소비 규칙은 contracts/README.md "소비자 공통"을 따른다: 수동 ack, DB에 반영한 뒤 ack.
 * run.result.queue에는 dead letter 큐가 없다. 읽지 못한 메시지와 재전달 한도를 넘긴 메시지는 사라지고,
 * 그 실행은 조회할 때 제한 시간이 지나 FAILED가 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RunResultListener {
    private final RunResultService runResultService;
    private final ObjectMapper objectMapper;

    /** 두 종류가 섞여 오므로 __TypeId__ 헤더가 아니라 AMQP type 속성으로 나눈다. */
    @RabbitListener(queues = "run.result.queue", ackMode = "MANUAL")
    public void onResult(Message message, Channel channel) throws IOException {
        // 수동 ack 모드에서는 예외가 밖으로 나가도 컨테이너가 대신 응답하지 않는다. 모든 경로에서 직접 ack 또는 reject한다.
        long tag = message.getMessageProperties().getDeliveryTag();
        String type = message.getMessageProperties().getType();
        try {
            switch (String.valueOf(type)) {
                case "RunStarted" -> runResultService.started(read(message, RunStarted.class).runId());
                case "RunResult" -> runResultService.apply(read(message, RunResult.class));
                default -> throw new IllegalArgumentException("받지 않는 메시지 종류: " + type);
            }
            // 이미 반영된 결과와 지워진 실행의 결과도 다시 받을 이유가 없어 ack한다.
            channel.basicAck(tag, false);
        } catch (JacksonException | IllegalArgumentException e) {
            // 형식이 틀린 메시지는 다시 받아도 같다.
            log.error("읽지 못한 메시지를 버린다(type={}): {}", type, e.getMessage());
            channel.basicReject(tag, false);
        } catch (RuntimeException e) {
            // basic.nack는 delivery-count를 올리지 않아 한도가 걸리지 않는다. 반드시 reject를 쓴다.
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
}
