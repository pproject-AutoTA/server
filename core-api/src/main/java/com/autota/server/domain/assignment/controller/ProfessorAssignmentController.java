package com.autota.server.domain.assignment.controller;

import com.autota.server.domain.assignment.dto.ProfessorAssignmentRequest;
import com.autota.server.domain.assignment.dto.ProfessorAssignmentResponse;
import com.autota.server.domain.assignment.dto.ScoreReleaseRequest;
import com.autota.server.domain.assignment.dto.ScoreReleaseResponse;
import com.autota.server.domain.assignment.service.ProfessorAssignmentService;
import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "과제")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProfessorAssignmentController {
    private final ProfessorAssignmentService professorAssignmentService;

    /** 과제 등록. 본인이 개설한 수업에만 등록할 수 있다. */
    @ApiSuccess(HttpStatus.CREATED)
    @ApiException({ErrorCode.COURSE_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @PostMapping("/professor/courses/{courseId}/assignments")
    public ApiResponse<ProfessorAssignmentResponse> createAssignment(@AuthenticationPrincipal AuthUser authUser,
                                                                     @Valid @RequestBody ProfessorAssignmentRequest request,
                                                                     @PathVariable Long courseId) {
        return ApiResponse.created(
                professorAssignmentService.createAssignment(request, courseId, authUser)
        );
    }

    /**
     * 점수 공개. 과제의 점수를 학생에게 공개하고, 공개된 순간의 성적(조정했으면 조정 점수, 아니면 자동 점수)이 확정 점수다.
     * releaseAt을 주면 그 시각에, 주지 않으면 바로 공개한다. 공개 시각은 마감 뒤여야 한다.
     * 공개 전에는 다시 불러 시각을 바꿀 수 있고, 공개된 뒤에 부르면 COMMON-400이다.
     */
    @ApiException({ErrorCode.ASSIGNMENT_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @PatchMapping("/professor/assignments/{assignmentId}/score-release")
    public ApiResponse<ScoreReleaseResponse> releaseScores(@AuthenticationPrincipal AuthUser authUser,
                                                           @Valid @RequestBody(required = false) ScoreReleaseRequest request,
                                                           @PathVariable Long assignmentId) {
        return ApiResponse.ok(professorAssignmentService.releaseScores(assignmentId, request, authUser));
    }
}
