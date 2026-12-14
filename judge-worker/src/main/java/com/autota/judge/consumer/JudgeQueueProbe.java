package com.autota.judge.consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** judge.queue에 기다리는 제출이 있는지 브로커에 묻는다. 코드 실행이 제출 채점에 양보할 때 쓴다. */
@Component
public class JudgeQueueProbe {

    private static final Logger log = LoggerFactory.getLogger(JudgeQueueProbe.class);

    static final String JUDGE_QUEUE = "judge.queue";

    private final RabbitTemplate rabbitTemplate;

    public JudgeQueueProbe(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * 큐를 선언하지 않고 메시지 수만 읽는다(passive). 워커가 이미 받아 채점 중인 제출은 세지 않는다.
     * run.queue를 소비하는 채널로 묻지 않는다. 물음이 실패하면 브로커가 그 채널을 닫아, 받은 실행 요청에 응답하지 못한다.
     * 묻지 못하면 있다고 답한다. 실행은 미뤄도 되지만 제출 채점은 밀리면 안 된다.
     */
    public boolean hasWaiting() {
        try {
            Integer count = rabbitTemplate.execute(channel -> channel.queueDeclarePassive(JUDGE_QUEUE).getMessageCount());
            return count == null || count > 0;
        } catch (AmqpException e) {
            log.warn("judge.queue의 대기 수를 읽지 못했다: {}", e.getMessage());
            return true;
        }
    }
}
