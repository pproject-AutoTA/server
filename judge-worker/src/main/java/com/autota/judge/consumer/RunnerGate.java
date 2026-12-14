package com.autota.judge.consumer;

import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 컨테이너는 한 번에 하나만 띄운다. judge.queue와 run.queue의 리스너가 따로 돌기 때문에 여기서 맞춘다.
 * 둘을 같이 띄우면 채점 노드에 자리가 없어 뒤의 Job이 Pending으로 시작 제한 시간을 쓴다.
 */
@Component
public class RunnerGate {

    // 공정 모드: 기다린 순서대로 들어간다.
    private final Semaphore slot = new Semaphore(1, true);

    /** 자리가 날 때까지 기다린다. 제출 채점이 쓴다. */
    public void enter() throws InterruptedException {
        slot.acquire();
    }

    /**
     * 자리가 비어 있고 먼저 기다리는 제출 채점이 없을 때만 들어간다. 코드 실행이 쓴다.
     * 인자 없는 tryAcquire()는 공정 모드에서도 기다리는 쪽을 앞지르므로 쓰지 않는다.
     */
    public boolean tryEnter() throws InterruptedException {
        return slot.tryAcquire(0, TimeUnit.SECONDS);
    }

    public void leave() {
        slot.release();
    }
}
