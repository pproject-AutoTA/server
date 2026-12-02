package com.autota.server.domain.problem.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.problem.dto.ProblemCreateRequest;
import com.autota.server.domain.problem.dto.ProblemCreateResponse;
import com.autota.server.domain.problem.dto.ProfessorProblemResponse;
import com.autota.server.domain.problem.service.ProfessorProblemService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import com.autota.server.global.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "문제")
@RestController
@RequiredArgsConstructor
@RequestMapping("api/v1/professor")
public class ProfessorProblemController {
    private final ProfessorProblemService professorProblemService;

    /** 문제 등록. 테스트케이스를 함께 보낸다. */
    @ApiSuccess(HttpStatus.CREATED)
    @ApiException({ErrorCode.ASSIGNMENT_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @PostMapping("/assignments/{assignmentId}/problems")
    public ApiResponse<ProblemCreateResponse> createProblem(@AuthenticationPrincipal AuthUser authUser,
                                                            @PathVariable("assignmentId") long assignmentId,
                                                            @Valid @RequestBody ProblemCreateRequest request) {
        return ApiResponse.created(professorProblemService.createProblem(assignmentId, request, authUser));
    }

    /** 문제 상세(교수). 비공개 테스트케이스까지 나온다. */
    @ApiException({ErrorCode.PROBLEM_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @GetMapping("/problems/{problemId}")
    public ApiResponse<ProfessorProblemResponse> getProblem(@AuthenticationPrincipal AuthUser authUser,
                                                            @PathVariable("problemId") long problemId) {
        return ApiResponse.ok(professorProblemService.getProblem(problemId, authUser));
    }
}
