package com.autota.judge.message;

import java.time.Instant;

/** 실행 컨테이너를 띄우기 직전에 보낸다. 원본은 contracts/run-started.schema.json. */
public record RunStarted(long runId, String workerId, Instant startedAt) {

    public static final String TYPE = "RunStarted";
}
