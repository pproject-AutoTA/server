package com.autota.server.domain.problem.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.problem.dto.StudentProblemResponse;
import com.autota.server.domain.problem.service.StudentProblemService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "문제")
@RestController
@RequiredArgsConstructor
@RequestMapping("api/v1")
public class StudentProblemController {
    private final StudentProblemService studentProblemService;

    /** 문제 상세(학생). 테스트케이스는 공개된 것만 나온다. */
    @ApiException({ErrorCode.PROBLEM_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @GetMapping("/problems/{problemId}")
    public ApiResponse<StudentProblemResponse> getProblem(@AuthenticationPrincipal AuthUser authUser,
                                                          @PathVariable("problemId") long problemId) {
        return ApiResponse.ok(studentProblemService.getProblem(problemId, authUser));
    }
}
