package com.autota.judge.message;

import java.time.Instant;

/** 채점 컨테이너를 띄우기 직전에 보낸다. 원본은 contracts/judge-started.schema.json. */
public record JudgeStarted(long submissionId, int attempt, String workerId, Instant startedAt) {

    public static final String TYPE = "JudgeStarted";
}
