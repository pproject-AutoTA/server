package com.autota.server.domain.submission.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.submission.dto.MySubmissionDetailResponse;
import com.autota.server.domain.submission.dto.MySubmissionsResponse;
import com.autota.server.domain.submission.dto.SubmitRequest;
import com.autota.server.domain.submission.dto.SubmitResponse;
import com.autota.server.domain.submission.service.StudentSubmissionService;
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

import java.util.List;

@Tag(name = "제출")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class StudentSubmissionController {
    private final StudentSubmissionService studentSubmissionService;

    /**
     * 코드 제출. 저장하고 채점을 요청한 뒤 바로 돌아온다. 결과는 제출 상세 조회로 확인한다.
     * 과정 기록 수집을 켠 과제면 activity를 함께 보낸다. activity가 없거나 읽을 수 없어도 제출은 받는다.
     */
    @ApiSuccess(HttpStatus.ACCEPTED)
    @ApiException({ErrorCode.CODE_TOO_LARGE, ErrorCode.COURSE_FORBIDDEN, ErrorCode.PROBLEM_NOT_FOUND,
            ErrorCode.DEADLINE_PASSED, ErrorCode.RESUBMIT_NOT_ALLOWED})
    @PostMapping("/problems/{problemId}/submissions")
    public ApiResponse<SubmitResponse> submit(@AuthenticationPrincipal AuthUser user,
                                              @PathVariable("problemId") long problemId,
                                              @Valid @RequestBody SubmitRequest request) {
        return ApiResponse.accepted(studentSubmissionService.submit(user, problemId, request.code(),
                request.toActivity()));
    }

    /** 내 제출 이력. 문제 하나에 낸 제출이 최신순으로 나온다. */
    @ApiException({ErrorCode.COURSE_FORBIDDEN, ErrorCode.PROBLEM_NOT_FOUND})
    @GetMapping("/problems/{problemId}/submissions/me")
    public ApiResponse<List<MySubmissionsResponse>> getMySubmissions(@AuthenticationPrincipal AuthUser user,
                                                                     @PathVariable("problemId") long problemId) {
        return ApiResponse.ok(studentSubmissionService.getMySubmissions(user, problemId));
    }

    /** 내 제출 상세. 채점이 끝날 때까지 2초마다 조회한다. 마감 전에는 공개 테스트케이스만 나온다. */
    @ApiException({ErrorCode.SUBMISSION_FORBIDDEN, ErrorCode.SUBMISSION_NOT_FOUND})
    @GetMapping("/submissions/me/{submissionId}")
    public ApiResponse<MySubmissionDetailResponse> getMySubmission(@AuthenticationPrincipal AuthUser user,
                                @PathVariable("submissionId") long submissionId) {
        return ApiResponse.ok(studentSubmissionService.getMySubmission(user, submissionId));
    }
}
