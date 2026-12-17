package com.autota.server.domain.run.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.run.dto.RunCreateRequest;
import com.autota.server.domain.run.dto.RunDetailResponse;
import com.autota.server.domain.run.dto.RunResponse;
import com.autota.server.domain.run.service.StudentRunService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "코드 실행")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class StudentRunController {
    private final StudentRunService studentRunService;

    /**
     * 코드 실행. 제출하기 전에 코드를 공개 테스트케이스로 돌려 본다. 접수하고 바로 돌아오며 결과는 실행 결과 조회로 확인한다.
     * 성적과 제출 이력에 남지 않는다. 마감이 지났어도, 재제출 금지 문제여도 쓸 수 있다. 5초에 한 번만 요청할 수 있다.
     * pytest 문제는 지원하지 않는다.
     */
    @ApiSuccess(HttpStatus.ACCEPTED)
    @ApiException({ErrorCode.CODE_TOO_LARGE, ErrorCode.COURSE_FORBIDDEN, ErrorCode.PROBLEM_NOT_FOUND,
            ErrorCode.RUN_NOT_SUPPORTED, ErrorCode.RUN_TOO_FREQUENT})
    @PostMapping("/problems/{problemId}/runs")
    public ApiResponse<RunResponse> run(@AuthenticationPrincipal AuthUser user,
                                        @PathVariable("problemId") long problemId,
                                        @Valid @RequestBody RunCreateRequest request) {
        return ApiResponse.accepted(studentRunService.run(user, problemId, request.code()));
    }

    /**
     * 코드 실행 결과. 실행이 끝날 때까지 2초마다 조회한다. 케이스마다 입력, 기대 출력, 실제 출력, 판정과
     * 에러 메시지(Python traceback)가 나온다. 실행이 시작하지 못하거나(요청한 지 65초) 제한 시간 안에 끝나지 않으면 FAILED가 된다.
     */
    @ApiException({ErrorCode.RUN_FORBIDDEN, ErrorCode.RUN_NOT_FOUND})
    @GetMapping("/runs/me/{runId}")
    public ApiResponse<RunDetailResponse> getMyRun(@AuthenticationPrincipal AuthUser user,
                                                   @PathVariable("runId") long runId) {
        return ApiResponse.ok(studentRunService.getMyRun(user, runId));
    }
}
