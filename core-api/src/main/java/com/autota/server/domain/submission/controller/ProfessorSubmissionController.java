package com.autota.server.domain.submission.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.submission.dto.ProfessorSubmissionDetailResponse;
import com.autota.server.domain.submission.dto.ProfessorSubmissionsResponse;
import com.autota.server.domain.submission.dto.ScoreAdjustRequest;
import com.autota.server.domain.submission.dto.ScoreAdjustResponse;
import com.autota.server.domain.submission.dto.SubmissionActivityResponse;
import com.autota.server.domain.submission.service.ProfessorSubmissionService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "제출")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/professor")
public class ProfessorSubmissionController {
    private final ProfessorSubmissionService professorSubmissionService;

    /**
     * 제출 검토 목록. 수업에 참여한 학생마다 한 행이 학번순으로 나온다.
     * 학생이 이 문제에 낸 마지막 제출(성적 대상)과 점수를 싣고, 제출하지 않은 학생은 submission이 null이다.
     */
    @ApiException({ErrorCode.COURSE_FORBIDDEN, ErrorCode.PROBLEM_NOT_FOUND})
    @GetMapping("/problems/{problemId}/submissions")
    public ApiResponse<List<ProfessorSubmissionsResponse>> getSubmissions(@AuthenticationPrincipal AuthUser user,
                                                                          @PathVariable("problemId") long problemId) {
        return ApiResponse.ok(professorSubmissionService.getSubmissions(user, problemId));
    }

    /** 제출 상세(교수). 학생이 낸 코드와 케이스별 결과가 나온다. 마감 전에도 비공개 테스트케이스까지 나온다. */
    @ApiException({ErrorCode.COURSE_FORBIDDEN, ErrorCode.SUBMISSION_NOT_FOUND})
    @GetMapping("/submissions/{submissionId}")
    public ApiResponse<ProfessorSubmissionDetailResponse> getSubmission(@AuthenticationPrincipal AuthUser user,
                                                                        @PathVariable("submissionId") long submissionId) {
        return ApiResponse.ok(professorSubmissionService.getSubmission(user, submissionId));
    }

    /**
     * 제출 과정 지표 조회. 제출 때 브라우저가 보낸 과정 기록과 서버가 붙인 의심 라벨이 나온다.
     * 라벨은 참고 정보라 판정과 점수에 쓰지 않는다. 과정 기록 수집을 켜지 않은 과제면 기록과 라벨이 없다.
     * 화면 이탈 기록은 여기 없고 따로 조회한다.
     */
    @ApiException({ErrorCode.COURSE_FORBIDDEN, ErrorCode.SUBMISSION_NOT_FOUND})
    @GetMapping("/submissions/{submissionId}/activity")
    public ApiResponse<SubmissionActivityResponse> getActivity(@AuthenticationPrincipal AuthUser user,
                                                               @PathVariable("submissionId") long submissionId) {
        return ApiResponse.ok(professorSubmissionService.getActivity(user, submissionId));
    }

    /**
     * 점수 조정. 조정한 점수가 최종 점수가 되고 자동 점수는 그대로 남는다. 조정마다 이력이 쌓인다.
     * 마감 전이거나 채점이 끝나지 않은(FAILED 포함) 제출은 COMMON-400이다.
     */
    @ApiException({ErrorCode.COURSE_FORBIDDEN, ErrorCode.SUBMISSION_NOT_FOUND})
    @PatchMapping("/submissions/{submissionId}/score")
    public ApiResponse<ScoreAdjustResponse> adjustScore(@AuthenticationPrincipal AuthUser user,
                                                        @PathVariable("submissionId") long submissionId,
                                                        @Valid @RequestBody ScoreAdjustRequest request) {
        return ApiResponse.ok(professorSubmissionService.adjustScore(user, submissionId, request));
    }
}
