package com.autota.server.domain.problem.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.problem.dto.AwayEventRequest;
import com.autota.server.domain.problem.dto.StudentProblemResponse;
import com.autota.server.domain.problem.service.AwayEventService;
import com.autota.server.domain.problem.service.StudentProblemService;
import com.autota.server.global.common.ApiResponse;
import com.autota.server.global.exception.ErrorCode;
import com.autota.server.global.swagger.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@RequestMapping("api/v1")
public class StudentProblemController {
    private final StudentProblemService studentProblemService;
    private final AwayEventService awayEventService;

    /** 문제 상세(학생). 테스트케이스는 공개된 것만 나온다. */
    @ApiException({ErrorCode.PROBLEM_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @GetMapping("/problems/{problemId}")
    public ApiResponse<StudentProblemResponse> getProblem(@AuthenticationPrincipal AuthUser authUser,
                                                          @PathVariable("problemId") long problemId) {
        return ApiResponse.ok(studentProblemService.getProblem(problemId, authUser));
    }

    /**
     * 화면 이탈 기록. 문제 화면을 벗어났을 때와 돌아왔을 때 한 번씩 보낸다.
     * 전체화면 필수나 과정 기록 수집을 켠 과제에서 마감 전에만 저장하고, 1초 안에 겹친 이탈과 100회를 넘은 이탈은 저장하지 않는다.
     * 저장하지 않은 경우에도 성공으로 응답한다.
     */
    @ApiException({ErrorCode.PROBLEM_NOT_FOUND, ErrorCode.COURSE_FORBIDDEN})
    @PostMapping("/problems/{problemId}/away-events")
    public ApiResponse<Void> recordAwayEvent(@AuthenticationPrincipal AuthUser authUser,
                                             @PathVariable("problemId") long problemId,
                                             @Valid @RequestBody AwayEventRequest request) {
        awayEventService.record(problemId, request.type(), authUser);
        return ApiResponse.ok();
    }
}
