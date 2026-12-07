package com.autota.judge.message;

/** 케이스 판정. SKIPPED는 케이스에만 쓰고 제출 전체 판정에는 쓰지 않는다. */
public enum Verdict {
    AC, WA, TLE, MLE, RE, SKIPPED
}
