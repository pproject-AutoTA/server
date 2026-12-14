package com.autota.server.domain.run.dto;

import com.autota.server.domain.run.entity.RunStatus;
import com.autota.server.domain.submission.entity.Verdict;

import java.time.LocalDateTime;
import java.util.List;

/** 코드 실행 결과. 값이 없는 필드도 빼지 않고 null로 내린다. 문제 전체의 판정이나 점수는 없다. */
public record RunDetailResponse(
        Long id,
        Long problemId,
        RunStatus status,
        LocalDateTime requestedAt,
        LocalDateTime finishedAt,  // 끝나기 전이면 null
        List<Testcase> testcases   // 끝나기 전·FAILED면 빈 배열. 공개 케이스만
) {
    public record Testcase(
            int no,
            Verdict verdict,
            Integer timeMs,        // SKIPPED면 null
            String input,
            String expectedOutput,
            String actualOutput,   // 1KB까지. SKIPPED면 null
            String errorMessage    // 표준 에러의 마지막 4KB. 에러 출력이 없으면 null
    ) {
    }
}
