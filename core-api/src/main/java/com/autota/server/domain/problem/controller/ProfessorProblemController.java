package com.autota.server.domain.problem.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.problem.dto.AwayEventsResponse;
import com.autota.server.domain.problem.dto.ProblemCreateRequest;
import com.autota.server.domain.problem.dto.ProblemCreateResponse;
import com.autota.server.domain.problem.dto.ProfessorProblemResponse;
import com.autota.server.domain.problem.service.AwayEventService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "문제")
@RestController
@RequiredArgsConstructor
@RequestMapping("api/v1/professor")
public class ProfessorProblemController {
    private final ProfessorProblemService professorProblemService;
    private final AwayEventService awayEventService;

    /**
     * 문제 등록. judgeMode가 STDIO면 테스트케이스를, PYTEST면 테스트 코드를 함께 보낸다.
     * PYTEST는 두 파일의 최상위 test_ 함수가 하나씩 케이스가 된다. 클래스 안의 테스트는 세지 않고, parametrize는 나누지 않는다.
     * 테스트에서는 제출 코드를 from solution import 로 불러 쓴다. 시간 제한은 2000ms, 메모리 제한은 128MB 이상이어야 한다.
     */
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

    /**
     * 화면 이탈 기록 조회. 학생별로 묶어 학번순으로 나온다.
     * 기록이 없는 학생은 나오지 않고, 제출하지 않은 학생의 기록도 나온다. studentId를 주면 그 학생 것만 나온다.
     */
    @ApiException({ErrorCode.PROBLEM_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @GetMapping("/problems/{problemId}/away-events")
    public ApiResponse<List<AwayEventsResponse>> getAwayEvents(
            @AuthenticationPrincipal AuthUser authUser,
            @PathVariable("problemId") long problemId,
            @RequestParam(name = "studentId", required = false) Long studentId) {
        return ApiResponse.ok(awayEventService.getAwayEvents(problemId, studentId, authUser));
    }
}
